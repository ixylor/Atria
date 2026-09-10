CREATE TABLE "contact" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"display_name" text NOT NULL,
	"prefix" text,
	"given_name" text,
	"middle_name" text,
	"family_name" text,
	"suffix" text,
	"nickname" text,
	"organization" text,
	"job_title" text,
	"department" text,
	"birthday" date,
	"birthday_has_year" boolean DEFAULT true NOT NULL,
	"anniversary" date,
	"anniversary_has_year" boolean DEFAULT true NOT NULL,
	"notes" text,
	"starred" boolean DEFAULT false NOT NULL,
	"source_key" text,
	"source_hash" text,
	"last_synced_at" timestamp with time zone,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "contact_field" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"contact_id" uuid NOT NULL,
	"kind" text NOT NULL,
	"label" text,
	"value" text NOT NULL,
	"value_date" date,
	"value_has_year" boolean DEFAULT true NOT NULL,
	"position" integer DEFAULT 0 NOT NULL
);
--> statement-breakpoint
CREATE TABLE "contact_photo" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"contact_id" uuid NOT NULL,
	"variant" text NOT NULL,
	"source" text NOT NULL,
	"chat_id" text NOT NULL,
	"message_id" bigint NOT NULL,
	"file_unique_id" text NOT NULL,
	"file_id" text,
	"size_bytes" integer NOT NULL,
	"width" integer NOT NULL,
	"height" integer NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
ALTER TABLE "contact" ADD CONSTRAINT "contact_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "contact_field" ADD CONSTRAINT "contact_field_contact_id_contact_id_fk" FOREIGN KEY ("contact_id") REFERENCES "public"."contact"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "contact_photo" ADD CONSTRAINT "contact_photo_contact_id_contact_id_fk" FOREIGN KEY ("contact_id") REFERENCES "public"."contact"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "contact_owner_source_key" ON "contact" USING btree ("owner_id","source_key") WHERE "contact"."source_key" is not null and "contact"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "contact_owner_name" ON "contact" USING btree ("owner_id","display_name");--> statement-breakpoint
CREATE INDEX "contact_field_contact" ON "contact_field" USING btree ("contact_id","kind","position");--> statement-breakpoint
CREATE INDEX "contact_field_kind_value" ON "contact_field" USING btree ("kind","value");--> statement-breakpoint
CREATE UNIQUE INDEX "contact_photo_contact_variant" ON "contact_photo" USING btree ("contact_id","variant");