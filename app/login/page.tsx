import { headers } from "next/headers"
import { redirect } from "next/navigation"
import { auth } from "@/lib/auth"
import { TelegramLogin } from "./telegram-login"

export default async function LoginPage() {
  const session = await auth.api.getSession({ headers: await headers() })
  if (session) redirect("/drive")

  return (
    <main className="atrium-ground relative flex flex-1 items-center justify-center p-6">
      <TelegramLogin />
    </main>
  )
}
