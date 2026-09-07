import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { sha256 } from "@noble/hashes/sha2.js"
import { bytesToHex } from "@noble/hashes/utils.js"
import { CHUNK_SIZE } from "./rules"
import { UploadFailedError, uploadFile } from "./browser-uploader"

/** A File standing in for a browser pick, built from deterministic bytes. */
function fakeFile(size: number, name = "report.pdf") {
  const bytes = new Uint8Array(size)
  for (let i = 0; i < size; i++) bytes[i] = i % 251
  return { file: new File([bytes], name, { type: "application/pdf" }), bytes }
}

type Call = { url: string; init: RequestInit }

function routeFetch(handlers: {
  init?: (body: Record<string, unknown>) => Response
  chunk?: (index: number, call: Call) => Response
  complete?: (body: Record<string, unknown>) => Response
}) {
  const calls: Call[] = []
  const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init = {}) => {
    const url = String(input)
    calls.push({ url, init })
    if (url.includes("/api/upload/init")) {
      const body = JSON.parse(String(init.body)) as Record<string, unknown>
      return (
        handlers.init?.(body) ??
        Response.json({
          sessionId: "session-1",
          nodeId: "node-1",
          chunkSize: CHUNK_SIZE,
          totalChunks: Math.ceil(Number(body.size) / CHUNK_SIZE),
          receivedIndices: [],
        })
      )
    }
    if (url.includes("/api/upload/chunk")) {
      const index = Number(new URL(url, "http://localhost").searchParams.get("index"))
      return (
        handlers.chunk?.(index, { url, init }) ??
        Response.json({ index, sizeBytes: 0, deduplicated: false })
      )
    }
    if (url.includes("/api/upload/complete")) {
      const body = JSON.parse(String(init.body)) as Record<string, unknown>
      return handlers.complete?.(body) ?? Response.json({ nodeId: "node-1", status: "ready" })
    }
    throw new Error(`unexpected fetch to ${url}`)
  })
  return { spy, calls }
}

beforeEach(() => {
  // shouldAdvanceTime lets the uploader's backoff sleep resolve without the
  // test having to pump timers between awaits.
  vi.useFakeTimers({ shouldAdvanceTime: true })
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe("uploadFile", () => {
  it("posts every chunk in order and finishes with the whole-file hash", async () => {
    const { file, bytes } = fakeFile(CHUNK_SIZE * 2 + 10)
    let completed: Record<string, unknown> | undefined
    const { calls } = routeFetch({
      complete: (body) => {
        completed = body
        return Response.json({ nodeId: "node-1", status: "ready" })
      },
    })

    const result = await uploadFile(file)

    expect(result.nodeId).toBe("node-1")
    const indices = calls
      .filter((c) => c.url.includes("/api/upload/chunk"))
      .map((c) => Number(new URL(c.url, "http://localhost").searchParams.get("index")))
    expect(indices).toEqual([0, 1, 2])
    expect(completed?.sha256).toBe(bytesToHex(sha256(bytes)))
  })

  it("sends a per-chunk digest so the server can reject corruption early", async () => {
    const { file, bytes } = fakeFile(CHUNK_SIZE + 5)
    const { calls } = routeFetch({})

    await uploadFile(file)

    const first = calls.find((c) => c.url.includes("index=0"))
    const header = new Headers(first?.init.headers)
    expect(header.get("x-chunk-sha256")).toBe(bytesToHex(sha256(bytes.slice(0, CHUNK_SIZE))))
  })

  it("skips indices the server already has but still hashes them", async () => {
    const { file, bytes } = fakeFile(CHUNK_SIZE * 2)
    let completed: Record<string, unknown> | undefined
    const { calls } = routeFetch({
      init: () =>
        Response.json({
          sessionId: "session-1",
          nodeId: "node-1",
          chunkSize: CHUNK_SIZE,
          totalChunks: 2,
          receivedIndices: [0],
        }),
      complete: (body) => {
        completed = body
        return Response.json({ nodeId: "node-1", status: "ready" })
      },
    })

    await uploadFile(file)

    const indices = calls
      .filter((c) => c.url.includes("/api/upload/chunk"))
      .map((c) => Number(new URL(c.url, "http://localhost").searchParams.get("index")))
    expect(indices).toEqual([1])
    // The hash still covers the whole file, including the skipped chunk.
    expect(completed?.sha256).toBe(bytesToHex(sha256(bytes)))
  })

  it("honours Retry-After on 429 rather than hammering Telegram", async () => {
    const { file } = fakeFile(CHUNK_SIZE)
    let attempts = 0
    routeFetch({
      chunk: (index) => {
        attempts += 1
        if (attempts === 1) {
          return Response.json(
            { error: "rate-limited" },
            { status: 429, headers: { "retry-after": "1" } },
          )
        }
        return Response.json({ index, sizeBytes: CHUNK_SIZE, deduplicated: false })
      },
    })

    await uploadFile(file)

    expect(attempts).toBe(2)
  })

  it("reports progress that reaches the full file size", async () => {
    const { file } = fakeFile(CHUNK_SIZE * 2 + 10)
    routeFetch({})
    const seen: number[] = []

    await uploadFile(file, { onProgress: (p) => seen.push(p.uploadedBytes) })

    expect(seen.at(-1)).toBe(CHUNK_SIZE * 2 + 10)
  })

  it("gives up with the server's error code instead of retrying a 4xx forever", async () => {
    const { file } = fakeFile(CHUNK_SIZE)
    let attempts = 0
    routeFetch({
      chunk: () => {
        attempts += 1
        return Response.json({ error: "chunk-size-mismatch" }, { status: 400 })
      },
    })

    const error = (await uploadFile(file).catch((e) => e)) as UploadFailedError

    expect(error).toBeInstanceOf(UploadFailedError)
    expect(error.code).toBe("chunk-size-mismatch")
    expect(attempts).toBe(1)
  })

  it("surfaces a name collision from init without uploading anything", async () => {
    const { file } = fakeFile(CHUNK_SIZE)
    const { calls } = routeFetch({
      init: () => Response.json({ error: "name-taken" }, { status: 409 }),
    })

    const error = (await uploadFile(file).catch((e) => e)) as UploadFailedError

    expect(error.code).toBe("name-taken")
    expect(calls.some((c) => c.url.includes("/api/upload/chunk"))).toBe(false)
  })
})
