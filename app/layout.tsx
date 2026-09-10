import type { Metadata } from "next";
import { Archivo, Instrument_Serif } from "next/font/google";
import "./globals.css";
import { AntdRegistry } from '@ant-design/nextjs-registry';
import { AntdApp } from "./_components/antd-app";
import { AntdTheme } from "./_components/antd-theme";
import { UploadQueueProvider } from "./_components/upload-queue-provider";
import { UploadTray } from "./_components/upload-tray";

// Geist was the scaffold's default, which is exactly why it is gone: it is the
// typeface every create-next-app ships with. Instrument Serif carries the name
// and nothing else; Archivo does the reading.
const instrumentSerif = Instrument_Serif({
  variable: "--font-instrument-serif",
  subsets: ["latin"],
  weight: "400",
});

const archivo = Archivo({
  variable: "--font-archivo",
  subsets: ["latin"],
});

export const metadata: Metadata = {
  title: "Atria",
  description:
    "A private space for everything you keep — files, photos, and the people they belong to.",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html
      lang="en"
      className={`${instrumentSerif.variable} ${archivo.variable} h-full antialiased`}
    >
      <body className="min-h-full flex flex-col bg-umbra text-chalk">
        <AntdRegistry>
          <AntdTheme>
            <AntdApp>
              <UploadQueueProvider>
                {children}
                <UploadTray />
              </UploadQueueProvider>
            </AntdApp>
          </AntdTheme>
        </AntdRegistry>
      </body>
    </html>
  );
}
