/**
 * The Atria mark: the impluvium.
 *
 * A Roman atrium is the central court of a house, open to the sky through an
 * opening in the roof, with a basin below catching what falls through. The mark
 * is that room seen head-on — a frame broken open at the top, and the basin
 * resting inside it.
 *
 * The break in the top edge is the whole idea, and the only reason this is not
 * a generic rounded square: a space that is open to its owner and holds what
 * they put in. It replaces the inherited tick, which meant "backed up" — a
 * file-sync promise, narrower than what this app now is.
 *
 * Drawn as geometry rather than shipped as an asset so it stays sharp at any
 * size and takes its colours from the theme. `currentColor` on the frame is
 * deliberate: the frame belongs to whatever surface it sits on, while the basin
 * keeps the one warm colour in the palette.
 */
export function AtriaMark({
  size = 40,
  className,
}: {
  size?: number
  className?: string
}) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 32 32"
      fill="none"
      className={className}
      role="presentation"
      aria-hidden="true"
    >
      {/*
        One open path rather than a rect with a mask over it: the gap has to
        keep the stroke's round caps, which a mask would square off.
      */}
      <path
        d="M20 4 H22 A6 6 0 0 1 28 10 V22 A6 6 0 0 1 22 28 H10 A6 6 0 0 1 4 22 V10 A6 6 0 0 1 10 4 H12"
        stroke="currentColor"
        strokeWidth="2.8"
        strokeLinecap="round"
      />
      <rect x="9" y="19" width="14" height="4" rx="2" fill="var(--color-lumen)" />
    </svg>
  )
}

/**
 * Mark plus wordmark.
 *
 * The wordmark is set in the display serif, which is the one place the
 * interface uses it — everything else is the grotesque. A name deserves a
 * voice; a button does not.
 */
export function AtriaLogo({
  size = 40,
  className,
}: {
  size?: number
  className?: string
}) {
  return (
    <span className={`inline-flex items-center gap-3 ${className ?? ""}`}>
      <AtriaMark size={size} />
      <span
        className="font-display leading-none"
        style={{ fontSize: size * 0.72, letterSpacing: "-0.015em" }}
      >
        Atria
      </span>
    </span>
  )
}
