import { and, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { contact, contactPhoto } from "@/lib/db/schema"

export type PhotoVariant = "original" | "preview"
export type PhotoSource = "device" | "manual"

/**
 * 4 MiB, the same ceiling as `CHUNK_SIZE` and for the same reason: Vercel caps
 * a serverless request body at roughly 4.5 MB, so a larger original could not
 * reach this endpoint at all. It is a platform limit, not a product one — which
 * is why an avatar is uploaded whole while a file is chunked.
 */
export const MAX_CONTACT_PHOTO_BYTES = 4 * 1024 * 1024

/** What a browser or the phone may send. Anything else is refused unopened. */
export const ALLOWED_PHOTO_TYPES = ["image/jpeg", "image/png", "image/webp"] as const

export type PhotoPointer = {
  photoId: string
  chatId: string
  messageId: number
  fileId: string | null
  mimeType: string
  sizeBytes: number
}

export type StoredPhoto = {
  contactId: string
  variant: PhotoVariant
  source: PhotoSource
  mimeType: string
  chatId: string
  messageId: number
  fileUniqueId: string
  fileId: string | null
  sizeBytes: number
  width: number
  height: number
}

/** True when the contact exists and belongs to this owner. */
export async function ownsContact(ownerId: string, contactId: string): Promise<boolean> {
  const rows = await db
    .select({ id: contact.id })
    .from(contact)
    .where(and(eq(contact.id, contactId), eq(contact.ownerId, ownerId), isNull(contact.deletedAt)))
    .limit(1)

  return rows.length > 0
}

/**
 * Who last set this contact's photo, or null when it has none.
 *
 * Read before a sync upload so a device photo can stand aside: the owner
 * deliberately chose the manual one, and a nightly pass silently putting the
 * blurry phone photo back is the single most annoying thing this feature could
 * do.
 */
export async function currentPhotoSource(contactId: string): Promise<PhotoSource | null> {
  const rows = await db
    .select({ source: contactPhoto.source })
    .from(contactPhoto)
    .where(and(eq(contactPhoto.contactId, contactId), eq(contactPhoto.variant, "original")))
    .limit(1)

  return rows[0]?.source ?? null
}

/**
 * Stores one variant, replacing whatever was there.
 *
 * An upsert on `(contactId, variant)` rather than an insert, so a retried
 * upload costs nothing and cannot leave two rows competing to be the avatar.
 * The Telegram message the old row pointed at is left in place — the same thing
 * the rest of Atria does, since nothing is gained by racing to delete bytes.
 */
export async function upsertPhoto(photo: StoredPhoto): Promise<void> {
  await db
    .insert(contactPhoto)
    .values(photo)
    .onConflictDoUpdate({
      target: [contactPhoto.contactId, contactPhoto.variant],
      set: {
        source: photo.source,
        mimeType: photo.mimeType,
        chatId: photo.chatId,
        messageId: photo.messageId,
        fileUniqueId: photo.fileUniqueId,
        fileId: photo.fileId,
        sizeBytes: photo.sizeBytes,
        width: photo.width,
        height: photo.height,
      },
    })
}

/** Null both when there is no such photo and when the contact is not this owner's. */
export async function loadPhotoPointer(
  ownerId: string,
  contactId: string,
  variant: PhotoVariant,
): Promise<PhotoPointer | null> {
  const rows = await db
    .select({
      photoId: contactPhoto.id,
      chatId: contactPhoto.chatId,
      messageId: contactPhoto.messageId,
      fileId: contactPhoto.fileId,
      mimeType: contactPhoto.mimeType,
      sizeBytes: contactPhoto.sizeBytes,
    })
    .from(contactPhoto)
    .innerJoin(contact, eq(contact.id, contactPhoto.contactId))
    .where(
      and(
        eq(contactPhoto.contactId, contactId),
        eq(contactPhoto.variant, variant),
        eq(contact.ownerId, ownerId),
        isNull(contact.deletedAt),
      ),
    )
    .limit(1)

  return rows[0] ?? null
}

export async function persistPhotoFileId(photoId: string, fileId: string): Promise<void> {
  await db.update(contactPhoto).set({ fileId }).where(eq(contactPhoto.id, photoId))
}

/** Removes both variants. False when the contact is not this owner's. */
export async function clearPhoto(ownerId: string, contactId: string): Promise<boolean> {
  if (!(await ownsContact(ownerId, contactId))) return false

  await db.delete(contactPhoto).where(eq(contactPhoto.contactId, contactId))
  return true
}
