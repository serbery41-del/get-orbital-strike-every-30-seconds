import { z } from 'zod';
import { presetFamilies } from './presets';
import { creativePacks } from './creative-packs';
export const categories = ['All', 'Gaming', 'Documentary', 'Social Reminders', 'SaaS & Tech', 'Challenges', 'Motion Titles', 'Creative Packs'] as const;
export const paramsSchema = z.object({
  title: z.string().max(80), subtitle: z.string().max(160), accent: z.string().regex(/^#[0-9a-fA-F]{6}$/),
  secondary: z.string().regex(/^#[0-9a-fA-F]{6}$/), value: z.number().min(0).max(1000000),
  font: z.enum(['Inter', 'Space Grotesk', 'Montserrat', 'Bebas Neue', 'JetBrains Mono', 'Pixel']),
  speed: z.number().min(.5).max(1.5), sfx: z.boolean(), volume: z.number().min(0).max(1),
  soundStyle: z.enum(['chime','pop','retro','click']).default('chime'), scale: z.number().min(.5).max(1.5).default(1), offsetX: z.number().min(-250).max(250).default(0), offsetY: z.number().min(-150).max(150).default(0), entrance: z.enum(['slide','bounce','fade']).default('slide'), verified: z.boolean().default(true),
  avatar: z.string().max(800000).refine(v => !v || /^data:image\/(png|jpeg|webp|gif);base64,[a-zA-Z0-9+/=]+$/.test(v)),
});
export type Params = z.infer<typeof paramsSchema>;
export type Template = { id:string; title:string; category:string; description:string; tags:string[]; badge:string; defaults:Params; family?:string; icon?:string; pack?:string; decoration?:boolean; };
const defaults: Params = {title:'',subtitle:'',accent:'#b5ff4d',secondary:'#ffffff',value:72,font:'Inter',speed:1,sfx:true,volume:.5,soundStyle:'chime',scale:1,offsetX:0,offsetY:0,entrance:'slide',verified:true,avatar:''};
const originalTemplates: Template[] = [
 {id:'minecraft-objective-banner',title:'Objective unlocked',category:'Gaming',description:'A little victory, made legendary.',tags:['minecraft','achievement','pixel'],badge:'TRENDING',defaults:{...defaults,title:'OBJECTIVE COMPLETE',subtitle:'A new adventure awaits',value:72,accent:'#9ff66b',font:'Pixel'}},
 {id:'youtube-comment-typing-reveal',title:'The comment reveal',category:'Documentary',description:'Give the conversation a starring role.',tags:['youtube','comment','typing'],badge:'NEW',defaults:{...defaults,title:'@creativecorner',subtitle:'This changed the way I see everything.',value:248,accent:'#f4f4f0'}},
 {id:'playful-subscribe-pill',title:'Subscribe, please!',category:'Social Reminders',description:'A friendly nudge to hit subscribe.',tags:['youtube','subscribe','social'],badge:'POPULAR',defaults:{...defaults,title:'Join the community',subtitle:'New videos every week',value:125,accent:'#f04f42'}},
 {id:'shiny-3d-kinetic-title',title:'The big reveal',category:'Motion Titles',description:'Make an entrance they won’t forget.',tags:['title','3d','cinematic'],badge:'4K ALPHA',defaults:{...defaults,title:'THE BIG REVEAL',subtitle:'MAKE IT UNFORGETTABLE',accent:'#c7ff6e',font:'Space Grotesk'}},
 {id:'documentary-stat-counter',title:'Numbers that speak',category:'Documentary',description:'Turn a stat into a story.',tags:['stat','finance','data'],badge:'SFX INCLUDED',defaults:{...defaults,title:'THE BIG PICTURE',subtitle:'Growth over the last year',value:84,accent:'#c7ff6e'}},
 {id:'gaming-weapon-item-wheel',title:'Loadout selector',category:'Gaming',description:'Choose your next move.',tags:['gaming','weapon','hud'],badge:'4K ALPHA',defaults:{...defaults,title:'SELECT LOADOUT',subtitle:'Choose your next move',value:3,accent:'#f9d776'}},
 {id:'discord-message-notification',title:'A new message',category:'Gaming',description:'Bring the chat into your story.',tags:['discord','chat','notification'],badge:'NEW',defaults:{...defaults,title:'pixelpilot',subtitle:'Anyone up for another round?',value:24,accent:'#9a9fff'}},
 {id:'saas-feature-spotlight-card',title:'Feature spotlight',category:'SaaS & Tech',description:'The little detail that does a lot.',tags:['product','saas','feature'],badge:'SFX INCLUDED',defaults:{...defaults,title:'Everything in sync',subtitle:'Your workflow, beautifully connected.',accent:'#86edca'}},
 {id:'challenge-progress-tracker',title:'The challenge tracker',category:'Challenges',description:'Make every little milestone count.',tags:['challenge','progress','goal'],badge:'NEW',defaults:{...defaults,title:'THE 30 DAY CHALLENGE',subtitle:'One day closer to the goal',value:65,accent:'#f7d56c',soundStyle:'retro'}},
 {id:'creator-lower-third',title:'The name drop',category:'Motion Titles',description:'A very good introduction.',tags:['lower third','name','intro'],badge:'4K ALPHA',defaults:{...defaults,title:'ALEX MORGAN',subtitle:'Creator & storyteller',accent:'#c7ff6e',font:'Space Grotesk',soundStyle:'pop'}},
 {id:'chapter-title-card',title:'A new chapter',category:'Documentary',description:'Set the scene for what comes next.',tags:['chapter','title','documentary'],badge:'NEW',defaults:{...defaults,title:'THE BEGINNING',subtitle:'CHAPTER ONE',value:1,accent:'#f0cf8e',font:'Montserrat',soundStyle:'chime'}},
 {id:'stream-goal-alert',title:'The milestone moment',category:'Social Reminders',description:'Celebrate the people who show up.',tags:['stream','followers','goal'],badge:'TRENDING',defaults:{...defaults,title:'NEW MILESTONE!',subtitle:'Thank you for being here',value:80,accent:'#df9ef8',soundStyle:'pop'}},
 {id:'product-release-banner',title:'Ready for launch',category:'SaaS & Tech',description:'Share your next big update.',tags:['saas','release','launch'],badge:'NEW',defaults:{...defaults,title:'IT’S HERE',subtitle:'Introducing a better way to work',accent:'#90e8e2',soundStyle:'click'}}
];
const palette = ['#b5ff4d','#8de4ff','#f2bc86','#c8a7ff','#f5d271','#8be9c8','#f5a8a1','#a5b9ff','#c8ee93','#dfb1e3'];
const slug = (text:string) => text.toLowerCase().replace(/[^a-z0-9]+/g,'-').replace(/^-|-$/g,'');
export const presetTemplates: Template[] = presetFamilies.flatMap((family, familyIndex) => family.entries.map(([title,subtitle], index) => ({
 id:`preset-${family.id}-${slug(title)}`, title, category:family.category, description:family.description,
 tags:[family.name.toLowerCase(), family.id, ...title.toLowerCase().split(' ')], badge:index<2?'NEW':'SFX INCLUDED',
 family:family.id, icon:family.icon,
 defaults:{...defaults,title,subtitle,accent:palette[(index+familyIndex*3)%palette.length],value:35+(index*7)%66,
  font:family.category==='Gaming'?'JetBrains Mono':family.category==='Motion Titles'?'Space Grotesk':'Inter',soundStyle:family.sound}
})));
export const packTemplates: Template[] = creativePacks.flatMap(pack => [false,true].map(decoration => ({
 id:`pack-${pack.id}-${decoration?'overlay':'title'}`, title:decoration?`${pack.name} overlay`:pack.name,
 category:'Creative Packs', description:decoration?`Decorative overlay: ${pack.description}`:pack.description,
 tags:[pack.name.toLowerCase(),decoration?'overlay':'title','creative pack'],badge:decoration?'OVERLAY':'PACK',pack:pack.id,decoration,
 defaults:{...defaults,title:pack.title,subtitle:pack.subtitle,accent:pack.color,font:'Space Grotesk'}
})));
// Older variants remain addressable for existing collection saves and links.
const usedTitles = new Set(originalTemplates.map(t=>t.title.toLowerCase()));
const uniquePresetLayouts = presetFamilies.map(family => {
 const candidate=presetTemplates.find(t=>t.family===family.id && !usedTitles.has(t.title.toLowerCase()))!;
 usedTitles.add(candidate.title.toLowerCase());return candidate;
});
export const templates: Template[] = [...originalTemplates, ...uniquePresetLayouts, ...packTemplates];
const byId = new Map([...originalTemplates,...presetTemplates,...packTemplates].map(template => [template.id,template]));
export function getTemplate(id:string) { return byId.get(id); }
export const themes = [{name:'Leaf',color:'#b5ff4d'},{name:'Neon',color:'#54e5ff'},{name:'Noir',color:'#e9e8e1'},{name:'YouTube',color:'#f04f42'},{name:'Blurple',color:'#9294ff'},{name:'Gold',color:'#e9c667'}];
