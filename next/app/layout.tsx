import type { Metadata } from "next";
import { IBM_Plex_Mono, IBM_Plex_Sans } from "next/font/google";
import { ThemeProvider } from "@/context/ThemeContext";
import { UserProvider } from "@/context/UserContext";
import "./globals.css";

const fontSans = IBM_Plex_Sans({
  subsets: ["latin"],
  weight: ["400", "500", "600", "700"],
  variable: "--font-sans",
});

const fontMono = IBM_Plex_Mono({
  subsets: ["latin"],
  weight: ["400", "500", "600"],
  preload: false,
  variable: "--font-mono",
});

export const metadata: Metadata = {
  openGraph: {
    type: "website",
    siteName: "Expenser",
    images: [{
      url: "https://expenser-rdp.vercel.app/share.png",
      width: 1200,
      height: 630,
      alt: "Expenser · Expenses and balances",
    }],
  },
  twitter: { card: "summary_large_image" },
  title: "Expenser - Manage Your Finances",
  description: "Track your expenses, manage your balances, and take control of your financial life.",
  icons: {
    icon: "/expenser-icon.png",
    apple: "/expenser-icon.png",
  },
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html
      lang="en"
      className={`${fontSans.variable} ${fontMono.variable}`}
      suppressHydrationWarning
    >
      <body className="font-sans antialiased">
        <ThemeProvider>
          <UserProvider>{children}</UserProvider>
        </ThemeProvider>
      </body>
    </html>
  );
}
