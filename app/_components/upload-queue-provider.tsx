"use client"

import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useReducer,
  useRef,
} from "react"
import { useRouter } from "next/navigation"
import { UploadFailedError, uploadFile } from "@/lib/upload/browser-uploader"
import {
  initialQueueState,
  isActive,
  makeUploadItem,
  nextQueued,
  queueReducer,
  type UploadItem,
} from "./upload-queue-reducer"
import { generatePreview } from "./upload-preview"

export type UploadQueueApi = {
  items: UploadItem[]
  enqueue: (files: File[], parentId: string | null) => void
  cancel: (id: string) => void
  retry: (id: string) => void
  clearFinished: () => void
}

const UploadQueueContext = createContext<UploadQueueApi | null>(null)

/**
 * A finished upload only becomes visible when the server re-reads the listing,
 * but a fifty-file drop must not mean fifty refreshes.
 */
const REFRESH_DEBOUNCE_MS = 800

/**
 * Stores the preview for a finished upload.
 *
 * Never throws: a preview is decoration, and a file that uploaded correctly
 * must not be reported as failed because its thumbnail did not stick.
 */
async function storePreview(item: UploadItem, nodeId: string): Promise<void> {
  try {
    const preview = await generatePreview(item.file)
    if (!preview) return

    const query = new URLSearchParams({
      node: nodeId,
      w: String(preview.width),
      h: String(preview.height),
    })
    const response = await fetch(`/api/upload/preview?${query}`, {
      method: "POST",
      headers: { "content-type": "image/jpeg" },
      body: preview.blob,
    })
    if (!response.ok) {
      console.warn(`[upload-queue] preview rejected for ${item.name}: HTTP ${response.status}`)
    }
  } catch (error) {
    console.warn(`[upload-queue] could not store a preview for ${item.name}`, error)
  }
}

/**
 * Owns the upload queue and runs it.
 *
 * Mounted above the page in the root layout, which is the whole point: React
 * keeps this subtree mounted while the page below it swaps, so an upload
 * started on one screen keeps running as the user navigates.
 */
export function UploadQueueProvider({ children }: { children: React.ReactNode }) {
  const router = useRouter()
  const [state, dispatch] = useReducer(queueReducer, initialQueueState)

  const controllers = useRef(new Map<string, AbortController>())
  const running = useRef(false)
  const refreshTimer = useRef<ReturnType<typeof setTimeout> | null>(null)

  const scheduleRefresh = useCallback(() => {
    if (refreshTimer.current) clearTimeout(refreshTimer.current)
    refreshTimer.current = setTimeout(() => {
      refreshTimer.current = null
      router.refresh()
    }, REFRESH_DEBOUNCE_MS)
  }, [router])

  // The worker. Re-entrancy is guarded by a ref rather than by state, because
  // this effect re-runs on every reducer update and two overlapping runs would
  // upload the same file twice.
  useEffect(() => {
    const item = nextQueued(state)
    if (!item || running.current) return

    running.current = true
    const controller = new AbortController()
    controllers.current.set(item.id, controller)
    dispatch({ type: "started", id: item.id })

    void (async () => {
      try {
        const { nodeId } = await uploadFile(item.file, {
          parentId: item.parentId,
          signal: controller.signal,
          onProgress: ({ uploadedBytes }) =>
            dispatch({ type: "progress", id: item.id, uploadedBytes }),
        })

        dispatch({ type: "previewing", id: item.id, nodeId })
        await storePreview(item, nodeId)
        dispatch({ type: "succeeded", id: item.id })
        scheduleRefresh()
      } catch (cause) {
        if (controller.signal.aborted) {
          dispatch({ type: "canceled", id: item.id })
        } else {
          const errorCode = cause instanceof UploadFailedError ? cause.code : "unknown"
          dispatch({ type: "failed", id: item.id, errorCode })
        }
      } finally {
        controllers.current.delete(item.id)
        running.current = false
      }
    })()
  }, [state, scheduleRefresh])

  // A reload kills in-flight uploads. Nothing is lost — stored chunks stay in
  // the database and re-dropping the file resumes — but it is worth a warning.
  //
  // Depends on the derived `active` boolean rather than `state` itself: state
  // changes on roughly every `progress` dispatch (once per 4 MiB chunk), and
  // depending on it directly would tear down and re-add this listener on
  // every tick for no behavioral difference.
  const active = isActive(state)
  useEffect(() => {
    if (!active) return

    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener("beforeunload", warn)
    return () => window.removeEventListener("beforeunload", warn)
  }, [active])

  useEffect(() => {
    return () => {
      if (refreshTimer.current) clearTimeout(refreshTimer.current)
    }
  }, [])

  const api = useMemo<UploadQueueApi>(
    () => ({
      items: state.items,
      enqueue: (files, parentId) =>
        dispatch({
          type: "enqueue",
          items: files.map((file) =>
            makeUploadItem(file, parentId, `${Date.now()}-${crypto.randomUUID()}`),
          ),
        }),
      cancel: (id) => {
        // Abort first: the worker's catch reads `signal.aborted` to tell a
        // cancellation apart from a real failure.
        controllers.current.get(id)?.abort()
        dispatch({ type: "canceled", id })
      },
      retry: (id) => dispatch({ type: "retry", id }),
      clearFinished: () => dispatch({ type: "clear-finished" }),
    }),
    [state.items],
  )

  return <UploadQueueContext.Provider value={api}>{children}</UploadQueueContext.Provider>
}

export function useUploadQueue(): UploadQueueApi {
  const api = useContext(UploadQueueContext)
  if (!api) throw new Error("useUploadQueue must be used inside <UploadQueueProvider>")
  return api
}
