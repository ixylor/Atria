/** Telegram's caption ceiling. */
export const CAPTION_MAX_LENGTH = 1024

export type ChunkMeta = {
  nodeId: string
  index: number
  totalChunks: number
  name: string
  size: number
}

/**
 * A one-line JSON stamp on each chunk message.
 *
 * Nothing at runtime reads this — the spec's invariant is that Postgres holds
 * all truth, and the Bot API cannot read channel history anyway. It exists so a
 * human staring at the channel after losing the database can reconstruct which
 * bytes belong to which file, in what order.
 */
export function chunkCaption(meta: ChunkMeta): string {
  const core = {
    v: 1,
    node: meta.nodeId,
    i: meta.index,
    n: meta.totalChunks,
    size: meta.size,
  }
  const full = JSON.stringify({ ...core, name: meta.name })
  // The name is the only unbounded field, so it is the only one worth dropping.
  return full.length <= CAPTION_MAX_LENGTH ? full : JSON.stringify(core)
}
