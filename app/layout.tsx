import type { Metadata } from "next";
import { Geist, Geist_Mono } from "next/font/google";
import "./globals.css";
import { AntdRegistry } from '@ant-design/nextjs-registry';
import { AntdApp } from "./_components/antd-app";
import { UploadQueueProvider } from "./_components/upload-queue-provider";
import { UploadTray } from "./_components/upload-tray";

const geistSans = Geist({
  variable: "--font-geist-sans",
  subsets: ["latin"],
});

const geistMono = Geist_Mono({
  variable: "--font-geist-mono",
  subsets: ["latin"],
});

export const metadata: Metadata = {
  title: "v-drive",
  description: "Your files, stored in Telegram.",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html
      lang="en"
      className={`${geistSans.variable} ${geistMono.variable} h-full antialiased`}
    >
      <body className="min-h-full flex flex-col">
        <AntdRegistry>
          <AntdApp>
            <UploadQueueProvider>
              {children}
              <UploadTray />
            </UploadQueueProvider>
          </AntdApp>
        </AntdRegistry>
      </body>
    </html>
  );
}
