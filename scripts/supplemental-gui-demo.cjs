/** Record real GUI operations against a fresh synthetic local workspace.
 * Run the GUI and lab in separate processes, then set HUNTASSIST_BROWSER_URL,
 * HUNTASSIST_LAB_URL, HUNTASSIST_PLAYWRIGHT and HUNTASSIST_BROWSER as needed.
 * No response, result, or application content is mocked. Captions only identify
 * the feature being exercised; outcomes are asserted from the rendered UI.
 */
const { mkdir, writeFile, readFile } = require('node:fs/promises');
const { createHash } = require('node:crypto');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(process.env.HUNTASSIST_PLAYWRIGHT || 'playwright');
const root = path.resolve(__dirname, '..');
const base = new URL(process.env.HUNTASSIST_BROWSER_URL || 'http://127.0.0.1:18765');
const lab = new URL(process.env.HUNTASSIST_LAB_URL || 'http://127.0.0.1:18787');
const output = path.resolve(process.env.HUNTASSIST_DEMO_DIR || path.join(root, 'target/supplemental-gui-demo'));
for (const url of [base, lab]) { assert.equal(url.hostname, '127.0.0.1'); assert.equal(url.protocol, 'http:'); }
const runId = new Date().toISOString();
const lessonTitle = 'Synthetic demo: reflection alone is not execution '+runId;
const manualObservation = 'Synthetic manual observation '+runId+': review output encoding in the catalog template; this is a lead, not a confirmed vulnerability.';
const pause = Number(process.env.HUNTASSIST_DEMO_PAUSE || 3500);

async function run() {
  await mkdir(output, { recursive: true });
  const applicationJarSha256=createHash('sha256').update(await readFile(path.join(root,'target/huntassist.jar'))).digest('hex');
  const browser = await chromium.launch({ executablePath: process.env.HUNTASSIST_BROWSER });
  const context = await browser.newContext({ viewport: { width: 1440, height: 1000 }, recordVideo: { dir: output, size: { width: 1440, height: 1000 } } });
  const page = await context.newPage();
  page.setDefaultTimeout(60000);
  page.setDefaultNavigationTimeout(300000);
  const started = Date.now();
  const chapters = [];
  let caption;
  let workspace = process.env.HUNTASSIST_DEMO_RESUME_WORKSPACE;
  async function show() {
    await page.evaluate(c => {
      document.getElementById('demo-caption')?.remove();
      const el = document.createElement('div'); el.id = 'demo-caption';
      Object.assign(el.style, { position:'fixed', left:'50%', bottom:'16px', transform:'translateX(-50%)', zIndex:'99999', width:'min(1080px,90vw)', background:'#0c1a24', color:'#e9f3f6', padding:'16px 20px', border:'2px solid #6bd7b2', borderRadius:'10px', boxShadow:'0 4px 18px #0009', font:'18px/1.4 system-ui', pointerEvents:'none' });
      const title = document.createElement('strong'); title.textContent = c.title; title.style.color = '#84efc8';
      const detail = document.createElement('div'); detail.textContent = c.detail;
      el.append(title, detail); document.body.append(el);
    }, caption);
  }
  async function chapter(id, title, detail) {
    chapters.push({ id, title, seconds: Math.round((Date.now()-started)/1000), status:'running' });
    console.log(JSON.stringify({started:id, seconds:chapters.at(-1).seconds}));
    caption = { title: id+' · '+title, detail }; await show(); await page.waitForTimeout(pause);
  }
  async function result(detail, selector) {
    caption.detail = detail;
    if (selector) await (typeof selector === 'string' ? page.locator(selector) : selector).evaluate(el => el.scrollIntoView({block:'start'}));
    await show(); await page.waitForTimeout(pause);
  }
  async function done(evidence) { Object.assign(chapters.at(-1), {status:'passed',endSeconds:Math.round((Date.now()-started)/1000),evidence}); console.log(JSON.stringify(chapters.at(-1))); }
  async function goto(url) { const r=await page.goto(new URL(url,base).href); assert.equal(r.status(),200); }
  async function section(route) { await goto(workspace+'/'+route); }
  async function readMain() { return page.locator('main').innerText(); }
  try {
    if (!workspace) {
    await page.goto(new URL('/practice/',lab).href);
    await chapter('F18','Harbor Desk synthetic practice website','Every account and record is fictional. All testing in this demonstration stays on this computer.');
    await page.getByRole('link',{name:'Open the lab guide',exact:true}).click();
    await result('The guide identifies vulnerable exercises and fixed comparison controls. HuntAssist currently automates XSS.', 'h1');
    await done('Real Harbor Desk home and lab guide rendered on loopback.');

    await goto('/');
    await page.getByLabel('Workspace name').fill('Stage 2 supplemental GUI '+runId);
    await page.getByLabel(/Included hosts/).fill('127.0.0.1\nshop.example.test');
    await page.getByLabel(/Excluded hosts/).fill('outside.example.test');
    await page.getByLabel(/Program restrictions/).fill('Synthetic course fixtures only; loopback testing.');
    await page.getByRole('button',{name:'Create workspace',exact:true}).click();
    workspace = new URL(page.url()).pathname.match(/^\/projects\/[^/]+/)[0];
    assert.match(workspace,/\/projects\/[^/]+$/);

    await goto('/memory');
    await chapter('F04 / F16','Bug-type memory and reviewed lessons','Import original source text and structured methods. A new lesson remains a draft until reviewed.');
    await page.getByLabel('Memory bundle').setInputFiles(path.join(root,'samples/memory/xss.json'));
    await page.getByRole('button',{name:'Import memory bundle',exact:true}).click();
    await goto('/memory/xss');
    await result('The library retains source references, revisions, and structured methods.', '#methods');
    await page.getByLabel('Question or keywords').fill('HTML text context');
    await page.getByRole('button',{name:'Find context',exact:true}).click();
    assert.match(await readMain(),/HTML/);
    await result('Context retrieval returns the applicable retained methodology, rather than training a model.', 'h1');
    await page.getByLabel('Lesson title').fill(lessonTitle);
    await page.getByLabel('Explanation or correction').fill('On the loopback fixture, retain the rendering context and distinguish reflected input from the unique browser execution witness. A missing witness does not prove safety.');
    await page.getByRole('button',{name:'Save lesson for review',exact:true}).click();
    await result('The newly taught observation is a DRAFT; it is not trusted automatically.', '#lessons');
    const lesson=page.locator('#lessons li').filter({hasText:lessonTitle});
    await lesson.getByRole('button',{name:'Accept lesson',exact:true}).click();
    await result('The explicit reviewer decision changes the lesson to APPROVED.', '#lessons');
    assert.match(await page.locator('#lessons').innerText(),/APPROVED/);
    await done('Imported memory, retrieved context, created draft, and explicitly accepted lesson.');

    await section('source-review');
    await chapter('F12','Local source-template review','Analyze the repository synthetic Thymeleaf template. Source text stays local and is not sent to a model.');
    await page.getByLabel('Thymeleaf HTML template').setInputFiles(path.join(root,'samples/source-review/announcement.html'));
    await page.getByRole('button',{name:'Check template',exact:true}).click();
    await page.getByRole('heading',{name:'Review findings',exact:true}).waitFor();
    await result('Each finding reports the rule, source line and column, and remediation guidance.', 'h2:has-text("Review findings")');
    assert.match(await readMain(),/announcement\.html:\d+:\d+/);
    await done('Template review returned actual unescaped-output findings with source coordinates.');

    await section('testing');
    await chapter('F17','Select an exact captured request','Read a synthetic HAR locally; choose one scoped GET URL and query parameter. No request is sent during selection.');
    await page.getByText('Advanced testing controls',{exact:false}).first().click();
    await page.getByText('Choose a request from Burp XML or HAR',{exact:true}).click();
    const har={log:{version:'1.2',creator:{name:'HuntAssist synthetic demonstration',version:'1'},entries:[{startedDateTime:'2026-11-16T00:00:00Z',time:1,request:{method:'GET',url:new URL('/reflect?q=hello',lab).href,httpVersion:'HTTP/1.1',headers:[],queryString:[{name:'q',value:'hello'}],cookies:[],headersSize:-1,bodySize:0},response:{status:200,statusText:'OK',httpVersion:'HTTP/1.1',headers:[{name:'Content-Type',value:'text/html'}],cookies:[],content:{size:0,mimeType:'text/html',text:''},redirectURL:'',headersSize:-1,bodySize:0},cache:{},timings:{send:0,wait:1,receive:0}}]}};
    await page.getByLabel('Capture file').setInputFiles({name:'synthetic-loopback.har',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(har))});
    await page.getByRole('button',{name:'Read request choices',exact:true}).click();
    if (!(await page.locator('form[action$="/testing/choose"] select[name="parameter"]').isVisible())) await page.getByText('Advanced testing controls',{exact:false}).first().click();
    await result('The retained choice contains the exact GET URL and q parameter; session headers and bodies are excluded.');
    await page.locator('form[action$="/testing/choose"] select[name="parameter"]').selectOption('q');
    await page.getByRole('button',{name:'Use this request',exact:true}).click();
    if (!(await page.getByLabel('Full page URL').isVisible())) await page.getByText('Advanced testing controls',{exact:false}).first().click();
    assert.equal(await page.getByLabel('Full page URL').inputValue(),new URL('/reflect?q=hello',lab).href);
    await result('The chosen request pre-fills the planning form. Execution still requires a separate Run action.');
    await done('Synthetic HAR read and scoped query selected into plan form.');

    await chapter('F13 / F05 / F06','Memory-backed plans and browser evidence','The local model is deliberately disabled in this recording. The UI identifies the Java fallback and its memory references.');
    await page.getByLabel('Known rendering context').selectOption('HTML_TEXT');
    await page.getByRole('button',{name:'Prepare plan from memory',exact:true}).click();
    await page.getByRole('heading',{name:'Saved test plan',exact:true}).waitFor();
    await result('Saved planning status is explicit. Java owns the finite recipe grammar, proof function, and executable preview.', '#test-plan');
    await page.getByText('Validated recipe identity',{exact:true}).first().click();
    await result('A canonical recipe fingerprint is retained so the executor can recompile and verify the plan.');
    await page.getByRole('button',{name:'Run these tests',exact:true}).click({timeout:300000});
    await page.getByRole('heading',{name:'Test result',exact:true}).waitFor();
    const firstRun=await page.locator('#test-result').innerText();
    assert.match(firstRun,/Observed in the browser/);
    await result('The plain-marker baseline is reflection only; it does not establish execution.', '#test-result > ol > li:first-child');
    await result('The active canary produced this run’s unique browser execution witness.', '#test-result > ol > li:last-child');
    await done('Actual memory-backed plan and contained browser run produced a unique execution witness.');

    await page.goto(new URL('/practice/xss',lab).href);
    await chapter('F14','Completed focused XSS scan','The lab runs with --focus-xss: the same seven XSS exercises and controls, with explicit focused navigation. This does not claim coverage of the whole Harbor Desk site.');
    assert.match(await page.locator('body').innerText(),/FOCUSED XSS NAVIGATION/i);
    await result('The visible focused-mode label defines the demonstration scope. The scanner retains its ordinary safety and coverage limits.', 'h1');
    await section('testing');
    await page.getByLabel('Starting page URL').fill(new URL('/practice/xss',lab).href);
    await show();
    await page.getByRole('button',{name:'Scan this site for XSS',exact:true}).click();
    await page.getByRole('heading',{name:'Automatic scan result',exact:true}).waitFor();
    const scanChapter=chapters.at(-1);
    scanChapter.scanSubmittedSeconds=Math.round((Date.now()-started)/1000);
    scanChapter.progress=[];
    const scanUrl=page.url();
    const deadline=Date.now()+Number(process.env.HUNTASSIST_DEMO_SCAN_TIMEOUT_MS || 900000);
    let previous='';
    while (true) {
      const status=(await page.locator('#scan-result > .panel-heading > .tag').innerText()).trim();
      const counts=await page.locator('#scan-result > dl').innerText();
      const signature=status+' '+counts;
      if(signature!==previous) {
        const progress={seconds:Math.round((Date.now()-started)/1000),status,counts};
        scanChapter.progress.push(progress); console.log(JSON.stringify({scanProgress:progress})); previous=signature;
      }
      if(status!=='RUNNING') { assert.equal(status,'COMPLETED','The focused scan must genuinely complete.'); break; }
      assert.ok(Date.now()<deadline,'The focused scan exceeded its recording deadline.');
      await result('The scan runs in the background. Refresh reads real saved progress without resubmitting or restarting the scan.', '#scan-result');
      await Promise.all([
        page.waitForResponse(response => {
          const url=new URL(response.url());
          return response.request().isNavigationRequest() && response.request().frame()===page.mainFrame()
            && response.request().method()==='GET' && url.origin===base.origin
            && url.pathname===workspace+'/testing' && url.searchParams.get('scan')===new URL(scanUrl).searchParams.get('scan');
        }),
        page.getByRole('button',{name:'Refresh scan progress',exact:true}).click()
      ]);
    }
    scanChapter.completionObservedSeconds=Math.round((Date.now()-started)/1000);
    scanChapter.coverageStatus='COMPLETED within the explicitly focused XSS lab navigation';
    const scan=await page.locator('#scan-result').innerText();
    const items=page.locator('#scan-result > ol.review-list > li');
    const attempts=await items.evaluateAll(nodes=>nodes.map(node=>({status:node.querySelector('.panel-heading .tag').textContent.trim(),url:node.querySelector('p code').textContent.trim()})));
    const expected=['/practice/search','/practice/filter','/practice/preview','/practice/live','/practice/post-search','/practice/board','/practice/textarea'];
    const witnessed=[...new Set(attempts.filter(a=>a.status==='EXECUTION OBSERVED').map(a=>new URL(a.url).pathname))];
    assert.deepEqual([...witnessed].sort(),[...expected].sort());
    assert.ok(attempts.every(a=>!/(?:ERROR|INCOMPLETE|UNSUPPORTED|SKIPPED|BLOCKED)/.test(a.status)),JSON.stringify(attempts));
    const controls=['/practice/safe/search','/practice/safe/live','/practice/csp'];
    for(const control of controls) {
      const checks=attempts.filter(a=>new URL(a.url).pathname===control);
      assert.ok(checks.length>0,'Control must actually be tested: '+control);
      assert.ok(checks.every(a=>a.status!=='EXECUTION OBSERVED'));
    }
    scanChapter.witnessedPaths=witnessed;
    scanChapter.testedControlPaths=controls;
    await writeFile(path.join(output,'automatic-scan.txt'),scan+'\n');
    await writeFile(path.join(output,'automatic-scan-attempts.json'),JSON.stringify(attempts,null,2)+'\n');
    await result('COMPLETED: all seven expected XSS inputs produced unique witnesses. The tested fixed and CSP controls produced none.', '#scan-result');
    for(const expectedPath of expected) {
      const i=attempts.findIndex(a=>a.status==='EXECUTION OBSERVED' && new URL(a.url).pathname===expectedPath);
      await result('Actual saved execution evidence for '+expectedPath+'.',items.nth(i));
    }
    for(const control of controls) {
      const i=attempts.findIndex(a=>new URL(a.url).pathname===control);
      await result('Comparison control '+control+': no unique execution witness was observed. A negative result is bounded evidence.',items.nth(i));
    }
    await page.goto(new URL('/practice/safe/board',lab).href);
    assert.equal(await page.locator('#board-posts .board-message script').count(),0);
    assert.match(await page.locator('#board-posts').innerText(),/window\.__huntassistProof/);
    await result('The escaped board renders the actual stored canary as text, without creating script elements.', '#board-posts');
    await goto(scanUrl);
    await result('The saved completed scan remains available with its exact scope, counts, attempts, and coverage notes.', '#scan-result');
    await done('Actual focused scan COMPLETED with seven distinct XSS witness paths, three tested negative controls, no error/incomplete/unsupported/skipped attempts, and escaped stored-canary readback. '+scan.slice(0,1300));
    } else {
      assert.match(workspace, /^\/projects\/[a-f0-9-]+$/);
      assert.match(process.env.HUNTASSIST_DEMO_RESUME_SCAN || '', /^[a-f0-9-]+$/);
      await section('testing?scan='+process.env.HUNTASSIST_DEMO_RESUME_SCAN+'#scan-result');
      await chapter('F14','Saved automatic-scan progress','Continued recording after the browser navigation timeout. This is the actual saved scan state; a RUNNING or INCOMPLETE status does not mean complete coverage.');
      const scan = await page.locator('#scan-result').innerText();
      assert.match(scan,/Inputs discovered\s+[1-9]\d*/);
      assert.match(scan,/Browser execution observed\s+[1-9]\d*/);
      await result('Actual saved counts and coverage warnings are visible. The scan may continue in the background after this snapshot.', '#scan-result');
      await writeFile(path.join(output,'automatic-scan.txt'),scan+'\n');
      await done(scan.slice(0,2000));
    }

    await section('testing');
    await chapter('F15 / F10','Ephemeral session for one run','Use a synthetic bearer value only for this loopback test. It is masked in the form and never retained in the saved plan.');
    await page.getByText('Advanced testing controls',{exact:false}).first().click();
    await page.getByLabel('Full page URL').fill(new URL('/authenticated?q=hello',lab).href);
    await page.getByLabel('Parameter name').fill('q');
    await page.getByLabel('Known rendering context').selectOption('HTML_TEXT');
    await page.getByRole('button',{name:'Prepare plan from memory',exact:true}).click();
    await page.locator('#test-plan').getByText('Supply a session for this run',{exact:true}).click();
    await page.locator('#test-plan').getByLabel('Authorization header').fill('Bearer synthetic-lab-session');
    await result('Only a deliberately synthetic lab credential is supplied here. The password-style input hides its value.', '#test-plan');
    await page.getByRole('button',{name:'Run these tests',exact:true}).click({timeout:300000});
    await page.getByRole('heading',{name:'Test result',exact:true}).waitFor();
    assert.match(await page.locator('#test-result').innerText(),/Observed in the browser/);
    assert.doesNotMatch(await readMain(),/synthetic-lab-session/);
    assert.equal(await page.locator('#test-plan').getByLabel('Authorization header').inputValue(),'');
    await result('The authenticated fixture produced a unique execution witness with the one-run synthetic session.', '#test-result > ol > li:last-child');
    await page.locator('#test-plan').getByText('Supply a session for this run',{exact:true}).click();
    await result('The subsequent session form is empty. The supplied value is absent from rendered saved evidence.', '#test-plan form[action$="/run"]');
    await done('One-run synthetic bearer session accepted; session form cleared and value absent from rendered saved evidence. Private interactive sign-in is not shown.');

    await section('traffic');
    await page.getByLabel('Burp XML or HAR file').setInputFiles(path.join(root,'samples/traffic/guest.xml'));
    await page.getByLabel(/Capture profile/).fill('synthetic guest');
    await page.getByRole('button',{name:'Import traffic',exact:true}).click();
    await section('knowledge');
    await page.getByLabel(/Markdown, plain text or HTML/).setInputFiles(path.join(root,'samples/knowledge/defensive-xss.md'));
    await page.getByRole('button',{name:'Import note',exact:true}).click();
    await section('playbook');
    await chapter('F11 / F08 / F16','Reviewed playbook and result learning','Draft check cards from a note; approve a card before it can appear in a checklist. Record a sanitized manual observation.');
    await page.getByLabel('Latest note version').selectOption({index:1});
    await page.getByRole('button',{name:'Create draft cards',exact:true}).click();
    await result('New cards are DRAFT and MANUAL_ONLY. Imported note text is not executable.', 'h2:has-text("Card approval queue")');
    await page.getByRole('button',{name:'Approve',exact:true}).first().click();
    const choices=await page.getByLabel('Captured endpoint',{exact:true}).locator('option').allTextContents();
    const ix=choices.findIndex(x=>x.includes('/catalog')); assert.ok(ix>=0);
    await page.getByLabel('Captured endpoint',{exact:true}).selectOption({index:ix});
    await page.getByRole('button',{name:'Build checklist',exact:true}).click();
    await page.getByLabel('Tester outcome').first().selectOption('POSSIBLE_FINDING');
    await page.getByLabel('Observation note').first().fill(manualObservation);
    await page.getByRole('button',{name:'Record tester result',exact:true}).first().click();
    await result('The recorded outcome preserves provenance and creates a reviewable lesson draft.', 'h2:has-text("Tester results")');
    await goto('/memory/xss#lessons');
    for (let attempt=0; attempt<15 && !(await page.locator('#lessons').innerText()).includes(manualObservation); attempt++) {
      await result('Waiting for the saved observation to be delivered as an unapproved memory draft.', '#lessons');
      await page.reload();
    }
    const delivered=page.locator('#lessons li').filter({hasText:manualObservation});
    assert.equal(await delivered.count(),1);
    assert.equal((await delivered.locator('.panel-heading .tag').innerText()).trim(),'DRAFT');
    await result('This exact manual observation is now visibly present as a DRAFT lesson. A separate review decision is required before retrieval.',delivered);
    await done('Drafted, approved and matched a playbook card, recorded a synthetic manual observation, and visibly centered its exact delivered DRAFT lesson.');

    await section('testing');
    await chapter('F01 / F10','Scope refusal and limitations','An excluded hostname is refused before target interaction. A missing witness is not proof that an input is safe.');
    await page.getByLabel('Starting page URL').fill('http://outside.example.test/');
    await page.getByRole('button',{name:'Scan this site for XSS',exact:true}).click();
    assert.match(await readMain(),/target host is outside this workspace.s scope/i);
    await result('The application refuses the excluded host; no external target is used in this demonstration.', 'h1');
    await done('Excluded hostname refused by workspace scope.');
  } catch (error) {
    if (chapters.length) Object.assign(chapters.at(-1),{status:'failed',error:error.message,endSeconds:Math.round((Date.now()-started)/1000)});
    await page.screenshot({path:path.join(output,'failure.png'),fullPage:true}).catch(()=>{});
    throw error;
  } finally {
    await writeFile(path.join(output,'chapters.json'),JSON.stringify({recordedAt:new Date().toISOString(),durationSeconds:Math.round((Date.now()-started)/1000),mode:'real GUI; synthetic loopback data; no mocked outputs',applicationJarSha256,browsers:{application:process.env.HUNTASSIST_APPLICATION_BROWSER_LABEL || 'Configured HuntAssist browser',recorder:process.env.HUNTASSIST_RECORDING_BROWSER_LABEL || 'Chromium for Playwright recording'},chapters},null,2)+'\n');
    const video=page.video();
    try { await context.close(); if(video)await video.saveAs(path.join(output,'supplemental-gui-demo.webm')); }
    finally { await browser.close(); }
  }
}
run().catch(error=>{console.error(error);process.exitCode=1});
