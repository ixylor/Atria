ALTER TABLE "storage_channel" ADD COLUMN "owner_id" text;--> statement-breakpoint
ALTER TABLE "storage_channel" ADD COLUMN "is_selected" boolean DEFAULT false NOT NULL;--> statement-breakpoint
ALTER TABLE "storage_channel" ADD CONSTRAINT "storage_channel_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "storage_channel_owner_selected" ON "storage_channel" USING btree ("owner_id") WHERE "storage_channel"."is_selected";--> statement-breakpoint
CREATE INDEX "storage_channel_owner" ON "storage_channel" USING btree ("owner_id");