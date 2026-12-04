'use client';
import { useEffect, useState } from 'react';
import type { Params } from '@/lib/templates';
type Props={params:Params;update:(patch:Partial<Params>)=>void;disabled?:boolean};
function NumberField({label,value,onChange,disabled}:{label:string;value:number;onChange:(n:number)=>void;disabled?:boolean}){
 const [text,setText]=useState(String(value));
 useEffect(()=>{setText(String(value))},[value]);
 const apply=(raw:string)=>{if(!/^-?\d+$/.test(raw))return;const n=Number(raw);if(Number.isFinite(n))onChange(Math.max(-1000000,Math.min(1000000,Math.trunc(n))))};
 return <label>{label}<input aria-label={label} type="text" inputMode="numeric" maxLength={9} value={text} disabled={disabled} onChange={e=>{const raw=e.target.value;if(!/^-?\d*$/.test(raw))return;setText(raw);apply(raw)}} onBlur={()=>{if(!/^-?\d+$/.test(text))setText(String(value));else{const n=Math.max(-1000000,Math.min(1000000,Number(text)));onChange(n);setText(String(n))}}}/></label>
}
export function CounterFields({params,update,disabled}:Props){return <div className="counter-fields"><NumberField label="Starting number" value={params.startValue} disabled={disabled} onChange={n=>update({startValue:n})}/><NumberField label="Finishing number" value={params.endValue} disabled={disabled} onChange={n=>update({endValue:n})}/><p>Counts up or down. Whole numbers from −1,000,000 to 1,000,000.</p></div>}
