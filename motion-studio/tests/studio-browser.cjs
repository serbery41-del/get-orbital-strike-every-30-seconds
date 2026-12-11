// Optional end-to-end check. Requires a Chromium executable and a running Studio server.
const { chromium } = require('playwright-core');
const { execFileSync } = require('node:child_process');
const { mkdtempSync, rmSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const assert = require('node:assert/strict');
const sharp = require('sharp');
const browserPath = process.env.STUDIO_BROWSER_EXECUTABLE;
if (!browserPath) throw new Error('Set STUDIO_BROWSER_EXECUTABLE to a Chromium executable.');
const ffmpeg = process.env.TEST_FFMPEG || 'ffmpeg';
const dir=mkdtempSync(join(tmpdir(),'leaf-studio-test-'));
(async()=>{
 let browser;
 try {
  const source=join(dir,'source.webm'), output=join(dir,'result.webm'), frame=join(dir,'frame.png');
  execFileSync(ffmpeg,['-hide_banner','-loglevel','error','-y','-f','lavfi','-i','color=c=black:s=320x180:r=24:d=3','-c:v','libvpx','-pix_fmt','yuv420p',source]);
  browser=await chromium.launch({executablePath:browserPath,args:['--no-sandbox','--autoplay-policy=no-user-gesture-required']});
  const page=await browser.newPage({acceptDownloads:true,viewport:{width:1440,height:1000}});const errors=[];page.on('pageerror',e=>errors.push(e.message));
  await page.goto((process.env.TEST_BASE_URL||'http://localhost:3000')+'/studio');
  assert.equal(await page.locator('select[aria-label="Choose a creative pack"] option').count(),20);
  await page.locator('.pack-asset').first().click();await page.getByLabel('Layer title').fill('MY STUDIO TEST');
  await page.locator('.pack-asset').nth(1).click();await page.getByLabel('Layer start').fill('1');
  await page.getByLabel('Timeline playhead').fill('1.5');assert.equal(await page.locator('.create-overlay').count(),2);
  await page.locator('input[type=file]').setInputFiles(source);await page.getByText('source.webm',{exact:false}).first().waitFor();
  await page.getByLabel('Project length').fill('2');await page.locator('.layer-clip').first().click();assert.equal(await page.getByLabel('Layer title').inputValue(),'MY STUDIO TEST');
  await page.getByRole('button',{name:'Corner counter Counts up or down'}).click();await page.getByLabel('Starting number').fill('-25');await page.getByLabel('Finishing number').fill('500');await page.getByLabel('Timeline playhead').fill('1.9');assert.equal(await page.locator('.create-overlay [data-counter-number]').textContent(), '500');
  const pending=page.waitForEvent('download',{timeout:45000});await page.getByRole('button',{name:'Export silent WebM'}).click();const download=await pending;await download.saveAs(output);
  execFileSync(ffmpeg,['-hide_banner','-loglevel','error','-y','-i',output,'-ss','1','-frames:v','1',frame]);
  const pixel=await sharp(frame).extract({left:640,top:360,width:1,height:1}).removeAlpha().raw().toBuffer();assert.ok(pixel[0]>50 && pixel[2]>50,'export should contain the purple orbit graphic over the black source video');
  await page.goto((process.env.TEST_BASE_URL||'http://localhost:3000')+'/editor/corner-number-counter');await page.getByLabel('Starting number').fill('-25');await page.getByLabel('Finishing number').fill('500');await page.getByRole('button',{name:'Pause',exact:true}).click();await page.getByLabel('Scrub animation').fill('0');await page.waitForTimeout(100);assert.equal(await page.locator('[data-counter-number]').textContent(),'-25');await page.getByLabel('Scrub animation').fill('90');await page.waitForTimeout(100);assert.equal(await page.locator('[data-counter-number]').textContent(),'500');await page.getByLabel('Starting number').fill('900');await page.getByLabel('Finishing number').fill('-10');await page.getByLabel('Scrub animation').fill('0');await page.waitForTimeout(100);assert.equal(await page.locator('[data-counter-number]').textContent(),'900');await page.getByLabel('Scrub animation').fill('90');await page.waitForTimeout(100);assert.equal(await page.locator('[data-counter-number]').textContent(),'-10');await page.getByLabel('App color theme').selectOption('ocean');assert.equal(await page.evaluate(()=>document.documentElement.dataset.appearance),'ocean');await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appearance==='ocean');
  await page.setViewportSize({width:390,height:844});await page.reload();assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth-innerWidth),0);
  assert.deepEqual(errors,[]);console.log('Studio browser test passed: packs, timeline, video import, layered WebM export and mobile layout.');
 } finally {if(browser)await browser.close();rmSync(dir,{recursive:true,force:true})}
})().catch(error=>{console.error(error);process.exitCode=1});
