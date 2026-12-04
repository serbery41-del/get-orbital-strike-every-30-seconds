import { create } from 'zustand';
import { temporal } from 'zundo';
import type { Params } from './templates';
type EditorStore = { params:Params|null; setParams:(p:Params)=>void; update:(p:Partial<Params>)=>void };
export const useEditorStore = create<EditorStore>()(temporal((set)=>({params:null,setParams:params=>set({params}),update:patch=>set(state=>state.params?{params:{...state.params,...patch}}:state)}),{limit:50,partialize:(state)=>({params:state.params})}));
