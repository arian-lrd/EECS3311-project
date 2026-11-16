/** Verify native GET refreshes with the application's fragment-free form contract.
 * Requires Playwright and a Chromium executable via HUNTASSIST_PLAYWRIGHT/BROWSER.
 * Uses only an ephemeral loopback HTTP server and writes its request-counter evidence.
 */
const assert=require('node:assert/strict');
const fs=require('node:fs/promises');
const path=require('node:path');
const root=path.resolve(__dirname,'..');
const http=require('node:http');
const {chromium}=require(process.env.HUNTASSIST_PLAYWRIGHT || 'playwright');
(async()=>{
 const template=await fs.readFile(path.join(root,'src/main/resources/templates/testing.html'),'utf8');
 const form=[...template.matchAll(/<form\b[\s\S]*?<\/form>/g)].map(m=>m[0]).find(f=>f.includes('name="scan"'));
 assert.ok(form,'The running result must render a refresh form.');
 assert.match(form,/method="get"/);
 const action=form.match(/th:action="([^"]+)"/)[1];
 assert.ok(!action.includes('#'),'A fragment would keep repeated submissions in the same document.');
 const results=[];
 const counts=new Map();
 const server=http.createServer((req,res)=>{
  const u=new URL(req.url,'http://127.0.0.1');counts.set(u.pathname,(counts.get(u.pathname)||0)+1);
  const fragment=u.pathname==='/fragment'?'#scan-result':'';
  res.writeHead(200,{'Content-Type':'text/html','Cache-Control':'no-store','Content-Security-Policy':"default-src 'none'; form-action 'self'"});
  res.end(`<html><head><link rel="icon" href="data:,"></head><body><div id="scan-result">actual response ${counts.get(u.pathname)}</div><form method="get" action="${u.pathname}${fragment}"><input type="hidden" name="scan" value="synthetic"><button type="submit">Refresh scan progress</button></form></body></html>`);
 });
 await new Promise(r=>server.listen(0,'127.0.0.1',r));
 const base='http://127.0.0.1:'+server.address().port;
 let browser;
 try{
  browser=await chromium.launch({executablePath:process.env.HUNTASSIST_BROWSER});
  for(const route of ['/fragment','/no-fragment']){
   const page=await browser.newPage();const requests=[];
   page.on('request',r=>{if(r.isNavigationRequest())requests.push({method:r.method(),url:r.url()});});
   await page.goto(base+route+'?scan=synthetic#scan-result');
   for(let click=1;click<=2;click++){
    const before=counts.get(route);let matched=false;
    await Promise.all([page.waitForResponse(r=>r.request().isNavigationRequest()&&r.request().frame()===page.mainFrame()&&r.request().method()==='GET'&&new URL(r.url()).searchParams.get('scan')==='synthetic',{timeout:1500}).then(()=>{matched=true;}).catch(()=>{}),page.getByRole('button',{name:'Refresh scan progress'}).click()]);
    const result={route,click,networkResponse:matched,requestCountBefore:before,requestCountAfter:counts.get(route),url:page.url(),requests:[...requests]};
    results.push(result);console.log(JSON.stringify(result));
    assert.equal(matched,route==='/no-fragment');
    assert.equal(counts.get(route),before+(route==='/no-fragment'?1:0));
   }
   await page.close();
  }
  const output=process.env.HUNTASSIST_REFRESH_CHECK_OUTPUT || path.join(root,'target/gui-refresh-navigation-check.json');
  await fs.mkdir(path.dirname(output),{recursive:true});
  await fs.writeFile(output,JSON.stringify({verifiedAt:new Date().toISOString(),formAction:action,results},null,2)+'\n');
 }finally{if(browser)await browser.close();await new Promise(r=>server.close(r));}
})().catch(e=>{console.error(e);process.exitCode=1;});
