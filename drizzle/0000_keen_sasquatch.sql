CREATE TABLE "node" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"parent_id" uuid,
	"kind" text NOT NULL,
	"name" text NOT NULL,
	"mime_type" text,
	"size" bigint DEFAULT 0 NOT NULL,
	"sha256" text,
	"status" text DEFAULT 'pending' NOT NULL,
	"encryption" jsonb,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "storage_channel" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"chat_id" text NOT NULL,
	"title" text,
	"is_active" boolean DEFAULT true NOT NULL,
	"last_used_at" timestamp with time zone,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "storage_channel_chat_id_unique" UNIQUE("chat_id")
);
--> statement-breakpoint
CREATE UNIQUE INDEX "node_owner_parent_name_live" ON "node" USING btree ("owner_id","parent_id","name") WHERE "node"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "node_owner_parent" ON "node" USING btree ("owner_id","parent_id");