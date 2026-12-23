import { mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
/** Register bundled fonts for librsvg/Fontconfig when rendering on the server. */
export function configureFonts(){
 const fonts=process.env.LEAFMOTION_FONTS_DIR||join(process.cwd(),'public','fonts');
 const dir=join(tmpdir(),'leafmotion-fontconfig');mkdirSync(dir,{recursive:true});
 const esc=(s:string)=>s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
 const path=join(dir,createHash('sha256').update(fonts).digest('hex').slice(0,12)+'.conf');
 writeFileSync(path,`<?xml version="1.0"?><!DOCTYPE fontconfig SYSTEM "fonts.dtd"><fontconfig><include ignore_missing="yes">/etc/fonts/fonts.conf</include><dir>${esc(fonts)}</dir><cachedir>${esc(dir)}</cachedir></fontconfig>`);
 process.env.FONTCONFIG_FILE=path;
}
