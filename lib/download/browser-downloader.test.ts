import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { sha256 } from "@noble/hashes/sha2.js"
import { bytesToHex } from "@noble/hashes/utils.js"
import { CHUNK_SIZE } from "@/lib/upload/rules"
import { DownloadFailedError, downloadFile } from "./browser-downloader"

const NODE_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

/** Two chunks: a full 4 MiB one and a 10-byte tail. */
function twoChunkFile() {
  const first = new Uint8Array(CHUNK_SIZE).fill(1)
  const second = new Uint8Array(10).fill(2)
  const whole = new Uint8Array(CHUNK_SIZE + 10)
  whole.set(first, 0)
  whole.set(second, CHUNK_SIZE)
  return { first, second, digest: bytesToHex(sha256(whole)) }
}

const { first, second, digest } = twoChunkFile()

const target = {
  id: NODE_ID,
  name: "clip.mp4",
  size: CHUNK_SIZE + 10,
  sha256: digest,
}

let fetchSpy: ReturnType<typeof vi.spyOn>

beforeEach(() => {
  fetchSpy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input: string | URL | Request) => {
    const index = Number(String(input).split("/").pop())
    return new Response(index === 0 ? first : second)
  })
})

afterEach(() => vi.restoreAllMocks())

describe("downloadFile", () => {
  it("fetches every chunk in order and reassembles the file", async () => {
    const blob = await downloadFile(target)

    expect(blob.size).toBe(CHUNK_SIZE + 10)
    expect(fetchSpy.mock.calls.map(([url]: [string | URL | Request]) => String(url))).toEqual([
      `/api/files/${NODE_ID}/chunk/0`,
      `/api/files/${NODE_ID}/chunk/1`,
    ])
  })

  it("reports progress per chunk against the real total", async () => {
    const progress: number[] = []

    await downloadFile(target, { onProgress: (p) => progress.push(p.downloadedBytes) })

    expect(progress).toEqual([CHUNK_SIZE, CHUNK_SIZE + 10])
  })

  /**
   * The end-to-end check. Per-chunk digests are verified server-side; this
   * catches a reassembly that put the right pieces in the wrong order.
   */
  it("refuses to hand back a Blob whose whole-file digest is wrong", async () => {
    const error = (await downloadFile({ ...target, sha256: "0".repeat(64) }).catch(
      (e) => e,
    )) as DownloadFailedError

    expect(error).toBeInstanceOf(DownloadFailedError)
    expect(error.code).toBe("hash-mismatch")
  })

  it("surfaces the server's error code", async () => {
    fetchSpy.mockResolvedValue(
      new Response(JSON.stringify({ error: "chunk-corrupt" }), {
        status: 502,
        headers: { "content-type": "application/json" },
      }),
    )

    const error = (await downloadFile(target).catch((e) => e)) as DownloadFailedError

    expect(error.code).toBe("chunk-corrupt")
  })

  it("stops immediately when aborted", async () => {
    const controller = new AbortController()
    controller.abort()

    await expect(downloadFile(target, { signal: controller.signal })).rejects.toThrow()
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it("handles a zero-byte file without fetching any chunk", async () => {
    const empty = { id: NODE_ID, name: "empty.txt", size: 0, sha256: bytesToHex(sha256(new Uint8Array())) }

    const blob = await downloadFile(empty)

    expect(blob.size).toBe(0)
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  // A file uploaded before hashing existed has no digest to check against;
  // refusing to download it would be worse than downloading it unverified.
  it("skips verification when the node has no stored digest", async () => {
    await expect(downloadFile({ ...target, sha256: null })).resolves.toBeInstanceOf(Blob)
  })
})

describe("chunkUrl", () => {
  it("defaults to the owner-scoped endpoint", async () => {
    await downloadFile({ id: "node-1", name: "a.bin", size: 1, sha256: null })

    expect(String(fetchSpy.mock.calls[0][0])).toBe("/api/files/node-1/chunk/0")
  })

  /**
   * The public share page reassembles the same way but has no session, so it
   * reads through a token-scoped path instead. Without this seam it would need
   * its own copy of the chunk loop and the digest check.
   */
  it("lets a caller route the same reassembly through another path", async () => {
    await downloadFile(
      { id: "node-1", name: "a.bin", size: 1, sha256: null },
      { chunkUrl: (id, index) => `/api/shared/tok/photos/${id}/chunk/${index}` },
    )

    expect(String(fetchSpy.mock.calls[0][0])).toBe("/api/shared/tok/photos/node-1/chunk/0")
  })
})
