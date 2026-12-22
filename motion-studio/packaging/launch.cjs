#!/usr/bin/env node
// The AppImage starts a local-only server and opens the system browser.
const {spawn}=require('node:child_process');
const {join}=require('node:path');
const http=require('node:http');
const root=join(__dirname,'app');
const port=Number(process.env.PORT||33557);
if(!Number.isInteger(port)||port<1024||port>65535){console.error('PORT must be between 1024 and 65535.');process.exit(1)}
const env={...process.env,HOSTNAME:'127.0.0.1',PORT:String(port),FFMPEG_PATH:process.env.FFMPEG_PATH||'ffmpeg',LEAFMOTION_DATA_DIR:process.env.LEAFMOTION_DATA_DIR||join(process.env.XDG_DATA_HOME||join(process.env.HOME||'.','.local','share'),'leafmotion')};
console.log(`Leafmotion is starting at http://127.0.0.1:${port}. Press Ctrl+C to stop.`);
const child=spawn(process.execPath,[join(root,'server.js')],{cwd:root,env,stdio:'inherit'});
child.on('error',error=>{console.error('Could not start Leafmotion:',error.message);process.exitCode=1});
child.on('exit',(code,signal)=>{if(timer)clearInterval(timer);if(!signal)process.exitCode=code??1});
for(const signal of ['SIGINT','SIGTERM'])process.on(signal,()=>{child.kill(signal)});
let attempts=0,opened=false;
const timer=setInterval(()=>{
 if(++attempts>120){clearInterval(timer);console.error('The server did not start. Check the terminal for errors.');return}
 const req=http.get(`http://127.0.0.1:${port}/`,res=>{res.resume();if(res.statusCode!==200||opened)return;opened=true;clearInterval(timer);if(process.env.LEAFMOTION_NO_BROWSER!=='1'){const browser=spawn('xdg-open',[`http://127.0.0.1:${port}/`],{detached:true,stdio:'ignore'});browser.on('error',()=>console.error('Open the URL above in your browser.'));browser.unref()}});
 req.on('error',()=>{});req.setTimeout(1000,()=>req.destroy());
},500);
