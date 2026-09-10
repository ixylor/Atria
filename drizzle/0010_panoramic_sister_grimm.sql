CREATE TABLE "mail_account" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"provider" text NOT NULL,
	"email" text NOT NULL,
	"access_token" text,
	"refresh_token" text,
	"token_expires_at" timestamp with time zone,
	"sync_window_days" integer,
	"backfill_cursor" text,
	"backfill_done" boolean DEFAULT false NOT NULL,
	"history_id" text,
	"status" text DEFAULT 'active' NOT NULL,
	"last_synced_at" timestamp with time zone,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "mail_attachment" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"message_id" uuid NOT NULL,
	"filename" text NOT NULL,
	"mime_type" text,
	"size" bigint DEFAULT 0 NOT NULL,
	"provider_attachment_id" text NOT NULL,
	"node_id" uuid,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "mail_message" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"account_id" uuid NOT NULL,
	"provider_message_id" text NOT NULL,
	"thread_id" text,
	"from_name" text,
	"from_email" text NOT NULL,
	"recipients" jsonb DEFAULT '{"to":[],"cc":[],"bcc":[]}'::jsonb NOT NULL,
	"subject" text,
	"sent_at" timestamp with time zone NOT NULL,
	"snippet" text,
	"body_text" text,
	"body_html" text,
	"is_read" boolean DEFAULT false NOT NULL,
	"category" text,
	"importance" text,
	"classified_at" timestamp with time zone,
	"search_vector" "tsvector" GENERATED ALWAYS AS (to_tsvector('simple', coalesce("mail_message"."subject", '') || ' ' || coalesce("mail_message"."from_name", '') || ' ' || coalesce("mail_message"."from_email", '') || ' ' || coalesce("mail_message"."body_text", ''))) STORED,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
ALTER TABLE "mail_account" ADD CONSTRAINT "mail_account_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "mail_attachment" ADD CONSTRAINT "mail_attachment_message_id_mail_message_id_fk" FOREIGN KEY ("message_id") REFERENCES "public"."mail_message"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "mail_message" ADD CONSTRAINT "mail_message_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "mail_message" ADD CONSTRAINT "mail_message_account_id_mail_account_id_fk" FOREIGN KEY ("account_id") REFERENCES "public"."mail_account"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "mail_account_owner_provider_email_live" ON "mail_account" USING btree ("owner_id","provider","email") WHERE "mail_account"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "mail_account_owner_live" ON "mail_account" USING btree ("owner_id") WHERE "mail_account"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "mail_attachment_message" ON "mail_attachment" USING btree ("message_id");--> statement-breakpoint
CREATE INDEX "mail_message_search" ON "mail_message" USING gin ("search_vector");--> statement-breakpoint
CREATE UNIQUE INDEX "mail_message_account_provider_id" ON "mail_message" USING btree ("account_id","provider_message_id");--> statement-breakpoint
CREATE INDEX "mail_message_owner_sent" ON "mail_message" USING btree ("owner_id","sent_at" DESC NULLS LAST) WHERE "mail_message"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "mail_message_unclassified" ON "mail_message" USING btree ("owner_id","sent_at" DESC NULLS LAST) WHERE "mail_message"."classified_at" is null and "mail_message"."deleted_at" is null;