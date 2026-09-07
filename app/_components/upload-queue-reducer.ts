export type UploadStatus =
  | "queued"
  | "uploading"
  | "previewing"
  | "done"
  | "error"
  | "canceled"

export type UploadItem = {
  /** Client-side id. Not the node id — an item exists before a node does. */
  id: string
  file: File
  name: string
  size: number
  parentId: string | null
  status: UploadStatus
  uploadedBytes: number
  errorCode?: string
  nodeId?: string
}

export type QueueState = { items: UploadItem[] }

export type QueueAction =
  | { type: "enqueue"; items: UploadItem[] }
  | { type: "started"; id: string }
  | { type: "progress"; id: string; uploadedBytes: number }
  | { type: "previewing"; id: string; nodeId: string }
  | { type: "succeeded"; id: string }
  | { type: "failed"; id: string; errorCode: string }
  | { type: "canceled"; id: string }
  | { type: "retry"; id: string }
  | { type: "clear-finished" }

export const initialQueueState: QueueState = { items: [] }

export function makeUploadItem(file: File, parentId: string | null, id: string): UploadItem {
  return {
    id,
    file,
    name: file.name,
    size: file.size,
    parentId,
    status: "queued",
    uploadedBytes: 0,
  }
}

const FINISHED: readonly UploadStatus[] = ["done", "error", "canceled"]
const IN_FLIGHT: readonly UploadStatus[] = ["uploading", "previewing"]

/** Applies a change to one item and leaves the rest untouched. */
function patch(
  state: QueueState,
  id: string,
  change: (item: UploadItem) => UploadItem,
): QueueState {
  let found = false
  const items = state.items.map((item) => {
    if (item.id !== id) return item
    found = true
    return change(item)
  })
  // An action for an id that has already been cleared is a race, not a bug;
  // returning the same object keeps React from re-rendering for nothing.
  return found ? { items } : state
}

export function queueReducer(state: QueueState, action: QueueAction): QueueState {
  switch (action.type) {
    case "enqueue":
      // Append: a drop during an active batch extends it rather than
      // discarding what is already in flight.
      return { items: [...state.items, ...action.items] }

    case "started":
      return patch(state, action.id, (item) => ({ ...item, status: "uploading" }))

    case "progress":
      return patch(state, action.id, (item) => ({
        ...item,
        uploadedBytes: action.uploadedBytes,
      }))

    case "previewing":
      return patch(state, action.id, (item) => ({
        ...item,
        status: "previewing",
        nodeId: action.nodeId,
      }))

    case "succeeded":
      return patch(state, action.id, (item) => ({ ...item, status: "done" }))

    case "failed":
      return patch(state, action.id, (item) => ({
        ...item,
        status: "error",
        errorCode: action.errorCode,
      }))

    case "canceled":
      return patch(state, action.id, (item) => ({ ...item, status: "canceled" }))

    case "retry":
      // Progress and error both have to go: a retry that kept the old
      // percentage would show a bar that never moves from where it died.
      return patch(state, action.id, (item) => ({
        ...item,
        status: "queued",
        uploadedBytes: 0,
        errorCode: undefined,
      }))

    case "clear-finished":
      return { items: state.items.filter((item) => !FINISHED.includes(item.status)) }

    default: {
      // A new QueueAction variant without a case here is a compile error rather
      // than a silently dropped action.
      const unhandled: never = action
      throw new Error(`unhandled queue action: ${JSON.stringify(unhandled)}`)
    }
  }
}

/**
 * The next file to upload, or nothing while one is already in flight.
 *
 * Serial by construction rather than by convention: one storage channel and
 * Telegram's one-message-per-second guidance mean a second concurrent file
 * would only earn 429s.
 */
export function nextQueued(state: QueueState): UploadItem | undefined {
  if (state.items.some((item) => IN_FLIGHT.includes(item.status))) return undefined
  return state.items.find((item) => item.status === "queued")
}

/** True while anything still needs to happen — what `beforeunload` asks. */
export function isActive(state: QueueState): boolean {
  return state.items.some(
    (item) => item.status === "queued" || IN_FLIGHT.includes(item.status),
  )
}

export function queueSummary(state: QueueState): {
  active: number
  total: number
  failed: number
} {
  return {
    active: state.items.filter(
      (item) => item.status === "queued" || IN_FLIGHT.includes(item.status),
    ).length,
    total: state.items.length,
    failed: state.items.filter((item) => item.status === "error").length,
  }
}
