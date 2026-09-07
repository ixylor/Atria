import { describe, expect, it } from "vitest"
import {
  initialQueueState,
  isActive,
  makeUploadItem,
  nextQueued,
  queueReducer,
  queueSummary,
  type QueueState,
} from "./upload-queue-reducer"

function fakeFile(name: string, size: number): File {
  return { name, size, type: "image/jpeg" } as File
}

function enqueued(...files: Array<[string, number]>): QueueState {
  const items = files.map(([name, size], i) => makeUploadItem(fakeFile(name, size), null, `i${i}`))
  return queueReducer(initialQueueState, { type: "enqueue", items })
}

describe("queueReducer", () => {
  it("adds files as queued with no progress", () => {
    const state = enqueued(["a.jpg", 100], ["b.jpg", 200])

    expect(state.items.map((i) => i.status)).toEqual(["queued", "queued"])
    expect(state.items.map((i) => i.uploadedBytes)).toEqual([0, 0])
  })

  it("appends to a queue that is already running rather than replacing it", () => {
    const running = queueReducer(enqueued(["a.jpg", 100]), { type: "started", id: "i0" })

    const state = queueReducer(running, {
      type: "enqueue",
      items: [makeUploadItem(fakeFile("c.jpg", 50), null, "i9")],
    })

    expect(state.items).toHaveLength(2)
    expect(state.items[0].status).toBe("uploading")
  })

  it("walks one item through the whole happy path", () => {
    let state = enqueued(["a.jpg", 100])
    state = queueReducer(state, { type: "started", id: "i0" })
    expect(state.items[0].status).toBe("uploading")

    state = queueReducer(state, { type: "progress", id: "i0", uploadedBytes: 60 })
    expect(state.items[0].uploadedBytes).toBe(60)

    state = queueReducer(state, { type: "previewing", id: "i0", nodeId: "n1" })
    expect(state.items[0].status).toBe("previewing")
    expect(state.items[0].nodeId).toBe("n1")

    state = queueReducer(state, { type: "succeeded", id: "i0" })
    expect(state.items[0].status).toBe("done")
  })

  it("records the error code so the tray can explain the failure", () => {
    const state = queueReducer(enqueued(["a.jpg", 100]), {
      type: "failed",
      id: "i0",
      errorCode: "name-taken",
    })

    expect(state.items[0]).toMatchObject({ status: "error", errorCode: "name-taken" })
  })

  /**
   * Retry has to clear the old error and the old progress, or the tray shows a
   * stale percentage from the previous attempt while the new one starts over.
   */
  it("returns a failed item to the queue with its progress and error cleared", () => {
    const failed = queueReducer(enqueued(["a.jpg", 100]), {
      type: "failed",
      id: "i0",
      errorCode: "chunk-corrupt",
    })

    const state = queueReducer(failed, { type: "retry", id: "i0" })

    expect(state.items[0]).toMatchObject({ status: "queued", uploadedBytes: 0 })
    expect(state.items[0].errorCode).toBeUndefined()
  })

  it("ignores an action for an id that is no longer in the queue", () => {
    const state = enqueued(["a.jpg", 100])

    const result = queueReducer(state, { type: "succeeded", id: "gone" })
    expect(result).toBe(state)
    expect(result.items).toBe(state.items)
  })

  it("drops finished, failed, and canceled items but keeps the running one", () => {
    let state = enqueued(["a.jpg", 1], ["b.jpg", 2], ["c.jpg", 3], ["d.jpg", 4])
    state = queueReducer(state, { type: "succeeded", id: "i0" })
    state = queueReducer(state, { type: "failed", id: "i1", errorCode: "x" })
    state = queueReducer(state, { type: "canceled", id: "i2" })
    state = queueReducer(state, { type: "started", id: "i3" })

    const cleared = queueReducer(state, { type: "clear-finished" })

    expect(cleared.items.map((i) => i.name)).toEqual(["d.jpg"])
  })
})

describe("nextQueued", () => {
  // Strictly serial: one storage channel and one message per second mean a
  // second concurrent file would only earn 429s.
  it("returns nothing while an item is in flight", () => {
    const state = queueReducer(enqueued(["a.jpg", 1], ["b.jpg", 2]), {
      type: "started",
      id: "i0",
    })

    expect(nextQueued(state)).toBeUndefined()
  })

  it("returns nothing while an item is having its preview stored", () => {
    let state = enqueued(["a.jpg", 1], ["b.jpg", 2])
    state = queueReducer(state, { type: "started", id: "i0" })
    state = queueReducer(state, { type: "previewing", id: "i0", nodeId: "n1" })

    expect(nextQueued(state)).toBeUndefined()
  })

  it("hands back the first queued item in order once nothing is in flight", () => {
    let state = enqueued(["a.jpg", 1], ["b.jpg", 2])
    state = queueReducer(state, { type: "started", id: "i0" })
    state = queueReducer(state, { type: "succeeded", id: "i0" })

    expect(nextQueued(state)?.name).toBe("b.jpg")
  })

  it("returns nothing for an empty queue", () => {
    expect(nextQueued(initialQueueState)).toBeUndefined()
  })
})

describe("isActive", () => {
  it("is false once every item has finished, however it finished", () => {
    let state = enqueued(["a.jpg", 1], ["b.jpg", 2])
    state = queueReducer(state, { type: "succeeded", id: "i0" })
    state = queueReducer(state, { type: "failed", id: "i1", errorCode: "x" })

    expect(isActive(state)).toBe(false)
  })

  it("is true while anything is queued or in flight", () => {
    expect(isActive(enqueued(["a.jpg", 1]))).toBe(true)
  })
})

describe("queueSummary", () => {
  it("counts what the collapsed tray line has to say", () => {
    let state = enqueued(["a.jpg", 1], ["b.jpg", 2], ["c.jpg", 3])
    state = queueReducer(state, { type: "succeeded", id: "i0" })
    state = queueReducer(state, { type: "failed", id: "i1", errorCode: "x" })

    expect(queueSummary(state)).toEqual({ active: 1, total: 3, failed: 1 })
  })
})
