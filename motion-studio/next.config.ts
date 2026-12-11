import type { NextConfig } from 'next';
const config: NextConfig = { output:'standalone', outputFileTracingExcludes: {'/*': ['./data/**']}, serverExternalPackages: ['sharp', '@ffmpeg-installer/linux-x64'], experimental: { serverActions: { bodySizeLimit: '2mb' } } };
export default config;
