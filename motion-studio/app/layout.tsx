import './globals.css';
import { Header } from '@/components/header';
import type { Metadata } from 'next';
export const metadata:Metadata={title:'Leafmotion — Make something move',description:'A little motion goes a long way. Explore and customize motion graphics for your next video.'};
export default function RootLayout({children}:{children:React.ReactNode}){return <html lang="en"><body><Header/>{children}</body></html>}
