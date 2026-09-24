CREATE TABLE "vault_document" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"type" text NOT NULL,
	"title" text,
	"holder_contact_id" uuid,
	"number" text,
	"issued_on" date,
	"expires_on" date,
	"notes" text,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "vault_file" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"document_id" uuid NOT NULL,
	"variant" text NOT NULL,
	"group_id" uuid NOT NULL,
	"position" integer DEFAULT 0 NOT NULL,
	"file_name" text,
	"mime_type" text NOT NULL,
	"size_bytes" integer NOT NULL,
	"width" integer,
	"height" integer,
	"chat_id" text NOT NULL,
	"message_id" bigint NOT NULL,
	"file_unique_id" text NOT NULL,
	"file_id" text,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
ALTER TABLE "vault_document" ADD CONSTRAINT "vault_document_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "vault_document" ADD CONSTRAINT "vault_document_holder_contact_id_contact_id_fk" FOREIGN KEY ("holder_contact_id") REFERENCES "public"."contact"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "vault_file" ADD CONSTRAINT "vault_file_document_id_vault_document_id_fk" FOREIGN KEY ("document_id") REFERENCES "public"."vault_document"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "vault_document_owner_live" ON "vault_document" USING btree ("owner_id") WHERE "vault_document"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "vault_document_owner_expires" ON "vault_document" USING btree ("owner_id","expires_on") WHERE "vault_document"."deleted_at" is null and "vault_document"."expires_on" is not null;--> statement-breakpoint
CREATE UNIQUE INDEX "vault_file_group_variant" ON "vault_file" USING btree ("group_id","variant");--> statement-breakpoint
CREATE INDEX "vault_file_document" ON "vault_file" USING btree ("document_id","position");