"use client"

import { useRouter } from "next/navigation"
import { Button } from "antd"
import { authClient } from "@/lib/auth/client"

export function SignOutButton() {
  const router = useRouter()

  return (
    <Button
      onClick={async () => {
        await authClient.signOut()
        router.replace("/login")
      }}
    >
      Sign out
    </Button>
  )
}
