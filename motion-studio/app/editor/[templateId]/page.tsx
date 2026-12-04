import { notFound } from 'next/navigation';
import { getTemplate } from '@/lib/templates';
import { Editor } from '@/components/editor';
export default async function Page({params}:{params:Promise<{templateId:string}>}){const {templateId}=await params;const template=getTemplate(templateId);if(!template)notFound();return <Editor template={template}/>}
