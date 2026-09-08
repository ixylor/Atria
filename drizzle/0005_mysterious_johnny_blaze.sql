CREATE TABLE "album" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"name" text NOT NULL,
	"cover_node_id" uuid,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "album_item" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"album_id" uuid NOT NULL,
	"node_id" uuid NOT NULL,
	"position" integer DEFAULT 0 NOT NULL,
	"added_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "album_share" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"album_id" uuid NOT NULL,
	"owner_id" text NOT NULL,
	"kind" text NOT NULL,
	"token" text,
	"telegram_user_id" text,
	"allow_download" boolean DEFAULT true NOT NULL,
	"revoked_at" timestamp with time zone,
	"last_viewed_at" timestamp with time zone,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "album_share_token_unique" UNIQUE("token")
);
--> statement-breakpoint
ALTER TABLE "album" ADD CONSTRAINT "album_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "album" ADD CONSTRAINT "album_cover_node_id_node_id_fk" FOREIGN KEY ("cover_node_id") REFERENCES "public"."node"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "album_item" ADD CONSTRAINT "album_item_album_id_album_id_fk" FOREIGN KEY ("album_id") REFERENCES "public"."album"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "album_item" ADD CONSTRAINT "album_item_node_id_node_id_fk" FOREIGN KEY ("node_id") REFERENCES "public"."node"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "album_share" ADD CONSTRAINT "album_share_album_id_album_id_fk" FOREIGN KEY ("album_id") REFERENCES "public"."album"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "album_share" ADD CONSTRAINT "album_share_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "album_owner_name_live" ON "album" USING btree ("owner_id","name") WHERE "album"."deleted_at" is null;--> statement-breakpoint
CREATE INDEX "album_owner" ON "album" USING btree ("owner_id");--> statement-breakpoint
CREATE UNIQUE INDEX "album_item_album_node" ON "album_item" USING btree ("album_id","node_id");--> statement-breakpoint
CREATE INDEX "album_item_album_position" ON "album_item" USING btree ("album_id","position");--> statement-breakpoint
CREATE INDEX "album_item_node" ON "album_item" USING btree ("node_id");--> statement-breakpoint
CREATE INDEX "album_share_album" ON "album_share" USING btree ("album_id");--> statement-breakpoint
CREATE INDEX "album_share_telegram_user" ON "album_share" USING btree ("telegram_user_id");--> statement-breakpoint
CREATE UNIQUE INDEX "album_share_album_telegram_live" ON "album_share" USING btree ("album_id","telegram_user_id") WHERE "album_share"."kind" = 'telegram' and "album_share"."revoked_at" is null;