import { z } from 'zod';
export const categories = ['All', 'Gaming', 'Documentary', 'Social Reminders', 'SaaS & Tech', 'Challenges', 'Motion Titles'] as const;
export const paramsSchema = z.object({
  title: z.string().max(80), subtitle: z.string().max(160), accent: z.string().regex(/^#[0-9a-fA-F]{6}$/),
  secondary: z.string().regex(/^#[0-9a-fA-F]{6}$/), value: z.number().min(0).max(1000000),
  font: z.enum(['Inter', 'Space Grotesk', 'Montserrat', 'Bebas Neue', 'JetBrains Mono', 'Pixel']),
  speed: z.number().min(.5).max(1.5), sfx: z.boolean(), volume: z.number().min(0).max(1),
  avatar: z.string().max(800000).refine(v => !v || /^data:image\/(png|jpeg|webp|gif);base64,[a-zA-Z0-9+/=]+$/.test(v)),
});
export type Params = z.infer<typeof paramsSchema>;
export type Template = { id:string; title:string; category:string; description:string; tags:string[]; badge:string; defaults:Params; };
const defaults: Params = {title:'',subtitle:'',accent:'#b5ff4d',secondary:'#ffffff',value:72,font:'Inter',speed:1,sfx:true,volume:.5,avatar:''};
export const templates: Template[] = [
 {id:'minecraft-objective-banner',title:'Objective unlocked',category:'Gaming',description:'A little victory, made legendary.',tags:['minecraft','achievement','pixel'],badge:'TRENDING',defaults:{...defaults,title:'OBJECTIVE COMPLETE',subtitle:'A new adventure awaits',value:72,accent:'#9ff66b',font:'Pixel'}},
 {id:'youtube-comment-typing-reveal',title:'The comment reveal',category:'Documentary',description:'Give the conversation a starring role.',tags:['youtube','comment','typing'],badge:'NEW',defaults:{...defaults,title:'@creativecorner',subtitle:'This changed the way I see everything.',value:248,accent:'#f4f4f0'}},
 {id:'playful-subscribe-pill',title:'Subscribe, please!',category:'Social Reminders',description:'A friendly nudge to hit subscribe.',tags:['youtube','subscribe','social'],badge:'POPULAR',defaults:{...defaults,title:'Join the community',subtitle:'New videos every week',value:125,accent:'#f04f42'}},
 {id:'shiny-3d-kinetic-title',title:'The big reveal',category:'Motion Titles',description:'Make an entrance they won’t forget.',tags:['title','3d','cinematic'],badge:'4K ALPHA',defaults:{...defaults,title:'THE BIG REVEAL',subtitle:'MAKE IT UNFORGETTABLE',accent:'#c7ff6e',font:'Space Grotesk'}},
 {id:'documentary-stat-counter',title:'Numbers that speak',category:'Documentary',description:'Turn a stat into a story.',tags:['stat','finance','data'],badge:'SFX INCLUDED',defaults:{...defaults,title:'THE BIG PICTURE',subtitle:'Growth over the last year',value:84,accent:'#c7ff6e'}},
 {id:'gaming-weapon-item-wheel',title:'Loadout selector',category:'Gaming',description:'Choose your next move.',tags:['gaming','weapon','hud'],badge:'4K ALPHA',defaults:{...defaults,title:'SELECT LOADOUT',subtitle:'Choose your next move',value:3,accent:'#f9d776'}},
 {id:'discord-message-notification',title:'A new message',category:'Gaming',description:'Bring the chat into your story.',tags:['discord','chat','notification'],badge:'NEW',defaults:{...defaults,title:'pixelpilot',subtitle:'Anyone up for another round?',value:24,accent:'#9a9fff'}},
 {id:'saas-feature-spotlight-card',title:'Feature spotlight',category:'SaaS & Tech',description:'The little detail that does a lot.',tags:['product','saas','feature'],badge:'SFX INCLUDED',defaults:{...defaults,title:'Everything in sync',subtitle:'Your workflow, beautifully connected.',accent:'#86edca'}}
];
export function getTemplate(id:string) { return templates.find(t=>t.id===id); }
export const themes = [{name:'Leaf',color:'#b5ff4d'},{name:'Neon',color:'#54e5ff'},{name:'Noir',color:'#e9e8e1'},{name:'YouTube',color:'#f04f42'},{name:'Blurple',color:'#9294ff'},{name:'Gold',color:'#e9c667'}];
