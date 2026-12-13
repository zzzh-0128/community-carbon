// Start local services and Seed-LocalDemo.ps1 first. No credentials are printed.
const { test, before, after }=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const {resolve}=require('node:path');
const {randomUUID}=require('node:crypto');
const {chromium}=require('playwright-core');
const settings=JSON.parse(readFileSync(resolve(__dirname,'../../.local/settings.json'),'utf8').replace(/^\uFEFF/,''));
const api=process.env.CARBON_API_ORIGIN||'http://127.0.0.1:8080';
const residentUrl=process.env.RESIDENT_URL||'http://127.0.0.1:5174';
const adminUrl=process.env.ADMIN_URL||'http://127.0.0.1:5173';
let browser;
before(async()=>{browser=await chromium.launch({executablePath:process.env.CHROME_PATH||'C:/Program Files/Google/Chrome/Application/chrome.exe',headless:true})});
after(async()=>{await browser?.close()});
async function call(path,token='',method='GET',body){
 const r=await fetch(api+'/api'+path,{method,headers:{...(token?{Authorization:'Bearer '+token}:{}),'Content-Type':'application/json'},body:body===undefined?undefined:JSON.stringify(body)});
 assert.ok(r.ok,method+' '+path+': '+r.status);return r.status===204?null:r.json();
}
const button=(page,text)=>page.locator('uni-button').filter({hasText:new RegExp('^\\s*'+text+'\\s*$')});
async function owner(){const token=(await call('/sessions','','POST',{username:'demo_owner',password:settings.demoPassword})).token;const community=(await call('/me/admin-communities',token)).find(c=>c.name==='青禾演示社区').id;return {token,community};}
async function resident(){
 const o=await owner(),username='report_'+randomUUID().replaceAll('-',''),password=randomUUID();
 await call('/accounts','','POST',{username,password});const token=(await call('/sessions','','POST',{username,password})).token;
 const application=await call(`/communities/${o.community}/member-applications`,token,'POST');
 await call(`/admin/communities/${o.community}/member-applications/${application.id}/decision`,o.token,'POST',{approved:true});
 const context=await browser.newContext({viewport:{width:390,height:844}}),page=await context.newPage();page.setDefaultTimeout(8000);
 await page.goto(residentUrl);await page.locator('input').nth(0).fill(username);await page.locator('input').nth(1).fill(password);await button(page,'登录').click();await page.locator('.balance').waitFor();
 return {...o,page,context,userToken:token,password};
}
async function admin(){const context=await browser.newContext({acceptDownloads:true}),page=await context.newPage();page.setDefaultTimeout(8000);await page.goto(adminUrl);await page.locator('input').nth(0).fill('demo_owner');await page.locator('input').nth(1).fill(settings.demoPassword);await page.getByRole('button',{name:'登录',exact:true}).click();await page.locator('.metrics').waitFor();return {page,context};}
const deferred=()=>{let resolve;const promise=new Promise(r=>resolve=r);return {promise,resolve}};

test('wrong deletion password preserves the resident session and allows preview retry',async()=>{
 const f=await resident();
 try{
  await f.page.locator('.bottom-nav uni-button').filter({hasText:'我的'}).click();
  await f.page.locator('uni-button').filter({hasText:'注销账号'}).click();
  const password=f.page.locator('input').nth(0);
  await password.fill('wrong');
  const rejected=f.page.waitForResponse(r=>r.url().endsWith('/api/me/deletion/preview')&&r.request().method()==='POST');
  await button(f.page,'验证并查看注销事项').click();
  assert.equal((await rejected).status(),400);
  await f.page.getByRole('alert').waitFor();
  await password.waitFor({state:'visible'});
  await call('/me',f.userToken);
  await password.fill(f.password);
  const retried=f.page.waitForResponse(r=>r.url().endsWith('/api/me/deletion/preview')&&r.request().method()==='POST');
  await button(f.page,'验证并查看注销事项').click();
  assert.equal((await retried).status(),200);
  await f.page.getByText('各期社区积分账户',{exact:true}).waitFor();
 }finally{await f.context.close()}
});

test('active resident reopens announcements after publication and deletion',async()=>{
 const f=await resident();let id;const title='公告回归 '+randomUUID();
 try {
  await f.page.locator('uni-button').filter({hasText:'社区公告'}).click();await f.page.getByText('当前社区公告',{exact:true}).waitFor();await button(f.page,'返回').click();
  id=(await call(`/admin/communities/${f.community}/announcements`,f.token,'POST',{title,content:'活动消息'})).id;
  await call(`/admin/communities/${f.community}/announcements/${id}/publish`,f.token,'POST');
  await f.page.locator('uni-button').filter({hasText:'社区公告'}).click();await f.page.getByText(title,{exact:true}).waitFor();
  await button(f.page,'返回').click();await call(`/admin/communities/${f.community}/announcements/${id}`,f.token,'DELETE');id=null;
  const refreshed=f.page.waitForResponse(r=>r.url().endsWith('/api/me/announcements')&&r.request().method()==='GET');
  const personal=f.page.waitForResponse(r=>r.url().endsWith('/api/me/notices')&&r.request().method()==='GET');
  await f.page.locator('uni-button').filter({hasText:'社区公告'}).click();await f.page.getByText('当前社区公告',{exact:true}).waitFor();
  const response=await refreshed;
  assert.equal(response.status(),200);
  assert.ok(!(await response.json()).some(notice=>notice.title===title));
  await response.finished();
  assert.equal((await personal).status(),200);
  await (await personal).finished();
  await f.page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));
  await f.page.waitForFunction(t=>!document.body.innerText.includes(t),title);
 }finally{if(id)await call(`/admin/communities/${f.community}/announcements/${id}`,f.token,'DELETE');await f.context.close()}
});

test('dashboard exports the displayed applied range while draft dates differ',async()=>{
 const {page,context}=await admin();
 try{
  const dates=page.locator('.report-filter input'),applied=await dates.evaluateAll(xs=>xs.map(x=>x.value));
  await dates.nth(0).fill('2025-01-01');await dates.nth(1).fill('2025-01-03');
  let query;await page.route('**/exports/orders?**',async route=>{query=new URL(route.request().url()).searchParams;await route.fulfill({contentType:'text/csv',body:'id\r\n1\r\n'})});
  const download=page.waitForEvent('download');await page.getByRole('button',{name:'导出订单 CSV',exact:true}).click();const file=await download;
  assert.equal(query.get('from'),applied[0]);assert.equal(query.get('to'),applied[1]);assert.equal(file.suggestedFilename(),`orders-${applied[0]}-${applied[1]}.csv`);
 }finally{await context.close()}
});

test('dashboard download filename keeps the request range when edits occur in flight',async()=>{
 const {page,context}=await admin(),gate=deferred(),started=deferred();
 try{
  const dates=page.locator('.report-filter input'),applied=await dates.evaluateAll(xs=>xs.map(x=>x.value));
  await page.route('**/exports/orders?**',async route=>{started.resolve();await gate.promise;await route.fulfill({contentType:'text/csv',body:'id\r\n1\r\n'})});
  const download=page.waitForEvent('download');await page.getByRole('button',{name:'导出订单 CSV',exact:true}).click();await started.promise;
  await dates.nth(0).fill('2025-01-01');await dates.nth(1).fill('2025-01-03');gate.resolve();
  assert.equal((await download).suggestedFilename(),`orders-${applied[0]}-${applied[1]}.csv`);
 }finally{gate.resolve();await context.close()}
});

test('resident overview ignores older slower account results and labels the applied scope',async()=>{
 const context=await browser.newContext(),page=await context.newPage();
 try{
  await page.goto(residentUrl);
  await page.evaluate(async()=>{
   const {createApp}=await import('/node_modules/@dcloudio/uni-h5-vue/dist/vue.runtime.esm.js');const {default:Overview}=await import('/src/pages/overview/index.vue');
   const requests=[];const root=document.createElement('div');root.id='report-regression';document.body.appendChild(root);
   const base={from:'2026-12-01',to:'2026-12-03',awardedPoints:0,carbonKg:0,activityCount:0,completedOrders:0,cancelledOrders:0,rejectedOrders:0,trend:[]};
   const vm=createApp(Overview,{accounts:[{membershipId:101,communityName:'历史社区'},{membershipId:202,communityName:'当前社区'}],api:{get:url=>requests.length===0&&!url.includes('membershipId')?Promise.resolve(base):new Promise(resolve=>requests.push({url,resolve}))}}).mount(root);
   window.reportRegression={requests,base,vm};vm.$.setupState.choose({detail:{value:'1'}});vm.$.setupState.choose({detail:{value:'2'}});
  });
  await page.evaluate(()=>{const f=window.reportRegression;f.requests[1].resolve({...f.base,awardedPoints:202})});
  await page.locator('#report-regression').getByText('期间实际奖励 202 分',{exact:true}).waitFor();
  await page.evaluate(()=>{const f=window.reportRegression;f.requests[0].resolve({...f.base,awardedPoints:101})});
  await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));
  assert.equal(await page.locator('#report-regression').getByText('期间实际奖励 202 分',{exact:true}).count(),1);
  await page.locator('#report-regression .applied-scope').filter({hasText:'账户 #202'}).waitFor();
 }finally{await context.close()}
});


