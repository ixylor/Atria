CREATE TABLE "event" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"owner_id" text NOT NULL,
	"title" text NOT NULL,
	"notes" text,
	"starts_on" date NOT NULL,
	"starts_at_minutes" integer,
	"ends_at_minutes" integer,
	"all_day" boolean DEFAULT true NOT NULL,
	"repeats_yearly" boolean DEFAULT false NOT NULL,
	"location" text,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
ALTER TABLE "event" ADD CONSTRAINT "event_owner_id_user_id_fk" FOREIGN KEY ("owner_id") REFERENCES "public"."user"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "event_owner_starts_on" ON "event" USING btree ("owner_id","starts_on");--> statement-breakpoint
CREATE INDEX "event_owner_live" ON "event" USING btree ("owner_id") WHERE "event"."deleted_at" is null;