import { MAX_PREVIEW_BYTES, PREVIEW_MAX_EDGE } from "@/lib/upload/rules"

export type PreviewKind = "image" | "video" | null

/**
 * Image types no browser decodes natively. Claiming a preview for these
 * produces a broken tile; returning null produces an honest placeholder.
 */
const UNDECODABLE_IMAGE_TYPES = new Set(["image/heic", "image/heif"])

export function previewKindFor(mimeType: string | null | undefined): PreviewKind {
  if (!mimeType) return null
  // Strip parameters ("video/mp4; codecs=avc1") and normalise case.
  const type = mimeType.split(";")[0].trim().toLowerCase()
  if (UNDECODABLE_IMAGE_TYPES.has(type)) return null
  if (type.startsWith("image/")) return "image"
  if (type.startsWith("video/")) return "video"
  return null
}

/**
 * Scales so the long edge is at most `maxEdge`, preserving aspect ratio and
 * never upscaling — a preview larger than the source would spend bytes
 * inventing detail. Dimensions floor at 1: a canvas of width 0 throws.
 */
export function fitWithin(
  width: number,
  height: number,
  maxEdge: number,
): { width: number; height: number } {
  const scale = Math.min(1, maxEdge / Math.max(width, height))
  return {
    width: Math.max(1, Math.round(width * scale)),
    height: Math.max(1, Math.round(height * scale)),
  }
}

export type GeneratedPreview = { blob: Blob; width: number; height: number }

/** Stepped down until the blob fits the byte cap. Below the last one, give up. */
const QUALITY_LADDER = [0.8, 0.6, 0.4]

/** A video that will not produce a frame must not hold the queue open. */
const VIDEO_FRAME_TIMEOUT_MS = 5000

function encode(canvas: HTMLCanvasElement, quality: number): Promise<Blob | null> {
  return new Promise((resolve) => canvas.toBlob(resolve, "image/jpeg", quality))
}

async function drawToPreview(
  source: CanvasImageSource,
  sourceWidth: number,
  sourceHeight: number,
): Promise<GeneratedPreview | null> {
  if (sourceWidth === 0 || sourceHeight === 0) return null

  const { width, height } = fitWithin(sourceWidth, sourceHeight, PREVIEW_MAX_EDGE)
  const canvas = document.createElement("canvas")
  canvas.width = width
  canvas.height = height
  const context = canvas.getContext("2d")
  if (!context) return null
  context.drawImage(source, 0, 0, width, height)

  for (const quality of QUALITY_LADDER) {
    const blob = await encode(canvas, quality)
    // A null blob means the encode itself failed (e.g. a tainted canvas), not
    // that the image was too big — stepping down quality cannot fix that, so
    // stop instead of retrying pointlessly.
    if (!blob) return null
    if (blob.size <= MAX_PREVIEW_BYTES) return { blob, width, height }
  }
  // Still too big at the lowest quality: no preview is better than one the
  // route will reject.
  return null
}

async function previewImage(file: File): Promise<GeneratedPreview | null> {
  const bitmap = await createImageBitmap(file)
  try {
    return await drawToPreview(bitmap, bitmap.width, bitmap.height)
  } finally {
    bitmap.close()
  }
}

/**
 * Grabs a frame from a muted video.
 *
 * Frame zero is often black, so it seeks a little way in. The element is
 * attached off-screen because some browsers will not seek a detached video,
 * and everything is torn down in `finally` so a failed decode leaks neither
 * the element nor the object URL.
 */
async function previewVideo(file: File): Promise<GeneratedPreview | null> {
  const url = URL.createObjectURL(file)
  const video = document.createElement("video")
  video.muted = true
  video.playsInline = true
  video.preload = "metadata"
  video.style.position = "fixed"
  video.style.left = "-9999px"
  video.style.width = "1px"
  video.style.height = "1px"
  document.body.append(video)

  try {
    const frame = new Promise<void>((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("video frame timeout")), VIDEO_FRAME_TIMEOUT_MS)
      video.addEventListener("seeked", () => {
        clearTimeout(timer)
        resolve()
      }, { once: true })
      video.addEventListener("error", () => {
        clearTimeout(timer)
        reject(new Error("video decode failed"))
      }, { once: true })
      video.addEventListener("loadedmetadata", () => {
        const duration = Number.isFinite(video.duration) ? video.duration : 0
        video.currentTime = Math.min(1, duration / 2)
      }, { once: true })
    })

    video.src = url
    await frame
    return await drawToPreview(video, video.videoWidth, video.videoHeight)
  } finally {
    video.remove()
    URL.revokeObjectURL(url)
  }
}

/**
 * Renders a small JPEG for one file, or `null` when it cannot.
 *
 * `null` is a first-class result: not media, media this browser cannot decode,
 * or a frame that never arrived all mean the same thing to the caller — this
 * file gets a placeholder tile. A preview is never worth failing an upload
 * over, so every error path here collapses to `null`.
 */
export async function generatePreview(file: File): Promise<GeneratedPreview | null> {
  const kind = previewKindFor(file.type)
  if (!kind) return null

  try {
    return kind === "image" ? await previewImage(file) : await previewVideo(file)
  } catch (error) {
    console.warn(`[preview] could not render a preview for ${file.name}`, error)
    return null
  }
}
