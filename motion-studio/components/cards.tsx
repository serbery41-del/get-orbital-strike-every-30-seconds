'use client';
import { useState } from 'react';
import Link from 'next/link';
import { ArrowUpRight, Bookmark, Check, Play } from 'lucide-react';
import { MotionPreview } from './motion-preview';
import { templateSvg } from '@/lib/visual';
import type { Template } from '@/lib/templates';
export function TemplateCard({template,index=0}:{template:Template;index?:number}){const [hover,setHover]=useState(false); const [saved,setSaved]=useState(false); async function bookmark(){const response=await fetch('/api/collections',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({action:'bookmark',templateId:template.id})});if(response.ok)setSaved(true);}
return <article className="template-card" onMouseEnter={()=>setHover(true)} onMouseLeave={()=>setHover(false)}><Link href={'/editor/'+template.id} className={'card-art art-'+index%8} aria-label={'Customize '+template.title}><span className="card-badge">{template.badge}</span>{hover?<MotionPreview id={template.id} params={template.defaults}/>:<div className="static-preview" dangerouslySetInnerHTML={{__html:templateSvg(template.id,template.defaults,42)}}/>}<span className="card-play"><Play size={11} fill="currentColor"/> PREVIEW</span><span className="card-open"><ArrowUpRight size={17}/></span></Link><div className="card-info"><div><div className="card-title">{template.title}</div><div className="card-category">{template.category} <span>·</span> 4 SEC</div></div><button className={'bookmark '+(saved?'saved':'')} onClick={bookmark} aria-label={saved?'Saved to collection':'Save to collection'} title={saved?'Saved to My favorites':'Save to My favorites'}>{saved?<Check size={17}/>:<Bookmark size={17}/>}</button></div></article>}
