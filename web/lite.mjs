const $=id=>document.getElementById(id)
let vm,pending,started=false,launcher,original,collection,activeQuery,custom=false,replaced=false
let queue=Promise.resolve()
function log(message){
  $('log').textContent=(message+'\n'+$('log').textContent).slice(0,6000)
}

function status(message){
  const disabled=message!=='Ready'
  $('state').textContent=message
  for(const button of document.querySelectorAll('button:not(#restart)'))button.disabled=disabled
  $('replace').disabled=disabled||custom||replaced
}
function send(s){vm.ccall('jvm_stdin_write_string',null,['string'],[s+'\n'])}
function rpc(payload){
  const task=queue.then(()=>new Promise((resolve,reject)=>{
    const body=JSON.stringify(payload)
    vm.FS.writeFile('/tmp/request',body)
    const timer=setTimeout(()=>{
      started=false
      status('Timeout · Restart JVM')
      reject(Error('JVM did not reply within 60 seconds. Restart to continue.'))
    },60000)
    pending={resolve,reject,timer,data:''}
    send('request')
  }))
  queue=task.catch(()=>{})
  return task
}
function output(line){
  if(line==='JBOX_PONG'&&!started&&vm){
    started=true
    status('Starting Lucene…')
    send('JBOX_COMPILE Launch\n'+launcher+'\nJBOX_END')
  }else if(line==='LITE_READY'){
    perform(initialize)
  }else if(line.startsWith('LITE_DATA ')&&pending)pending.data+=line.slice(10)
  else if(pending&&(line==='LITE_DONE'||line.startsWith('LITE_ERROR '))){
    const job=pending
    pending=null
    clearTimeout(job.timer)
    try{
      if(line!=='LITE_DONE')throw Error(line.slice(11))
      job.resolve(JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(job.data),c=>c.charCodeAt(0)))))
    }catch(e){job.reject(e)}
  }else if(!line.includes('JBOX_PONG'))log(line)
}
let running=false,initialized=false,broken=false
function fail(error){
  broken=true
  status('Restart needed')
  $('results').textContent=error.message
  log(error.message)
}
async function perform(action){
  if(running||broken)return
  running=true
  status('Working…')
  try{await action()}
  catch(error){
    if(!initialized||pending)fail(error)
    else $('results').textContent=error.message
  }finally{
    running=false
    if(!broken)status('Ready')
  }
}
async function initialize(){
  await rebuild(original,false)
  initialized=true
}
async function rebuild(docs,isCustom){
  if(!Array.isArray(docs)||docs.length<1||docs.length>100||JSON.stringify(docs).length>100000||
     docs.some(doc=>!doc||typeof doc!=='object'||Array.isArray(doc)||!Object.hasOwn(doc,'_id')))
    throw Error('Enter 1–100 documents with _id, up to 100,000 characters total.')
  const definition=JSON.parse($('definition').value)
  const result=await rpc({definition,documents:docs})
  $('runtime').textContent=result.runtime
  collection=docs
  custom=isCustom
  replaced=false
  $('diff').textContent=custom?'Reset the collection to try the Lantern House revision.':'Change Lantern House from maritime photographs to celestial charts. Lucene will rerun your query with the same document ID.'
  $('path').replaceChildren(new Option('All text fields','*'),...result.paths.map(p=>new Option(p,p)))
  update(result)
  await simple()
}
function update(result){
  $('docs').value=JSON.stringify(collection,null,2)
  $('count').textContent=result.count+' documents · '+result.paths.length+' mapped paths · in memory'
}
async function simple(){
  const path=$('path').value
  const text={text:{path:path==='*'?{wildcard:'*'}:path,query:$('terms').value}}
  const filter=[]
  if($('free').checked)filter.push({equals:{path:'admission.amount',value:0}})
  if($('access').checked)filter.push({equals:{path:'access.stepFree',value:true}})
  await search(filter.length?{compound:{must:[text],filter}}:text)
}
async function search(query){
  const start=performance.now()
  $('query').value=JSON.stringify(query,null,2)
  const result=await rpc({query})
  activeQuery=query
  const summary=result.total+(result.total===1?' match':' matches')+' · '+(performance.now()-start).toFixed(1)+' ms'+(result.total>10?' · top 10':'')
  log(summary)
  $('results').textContent=summary
  for(const {score,document:doc,explanation} of result.rows){
    const details=document.createElement('details'),heading=document.createElement('summary')
    const rank=document.createElement('code'),body=document.createElement('pre')
    rank.textContent=Number(score).toFixed(3)
    heading.append(rank,String(doc.name??doc.title??JSON.stringify(doc._id)))
    const snippet=document.createElement('small')
    snippet.textContent=String(doc.description??'Expand for source and score')
    heading.append(snippet)
    body.textContent=JSON.stringify(doc,null,2)+'\n\nLucene score explanation\n'+explanation
    details.append(heading,body)
    $('results').append(details)
  }
}
async function replace(){
  const second={...original[0],revision:2,description:'A gallery of celestial charts.',tags:['astronomy','charts']}
  const result=await rpc({documents:[second]})
  collection=[second,...original.slice(1)]
  replaced=true
  update(result)
  $('diff').textContent='Lantern House · revision 2 · maritime photographs → celestial charts. '
  const term=document.createElement('button')
  term.textContent='Search celestial'
  term.onclick=()=>example('celestial')
  $('diff').append(term)
  await search(activeQuery)
}
function example(term){
  $('terms').value=term
  $('path').value='*'
  perform(simple)
}
$('restart').onclick=()=>location.reload()
$('advanced').onclick=()=>perform(()=>search(JSON.parse($('query').value)))
$('replace').onclick=()=>perform(replace)
$('restore').onclick=()=>perform(async()=>{
  $('terms').value='maritime'
  $('definition').value=$('definition').defaultValue
  $('free').checked=$('access').checked=false
  await initialize()
})
$('apply').onclick=()=>perform(()=>rebuild(collection,custom||replaced))
$('import').onclick=()=>perform(()=>rebuild(JSON.parse($('docs').value),true))
for(const el of document.querySelectorAll('[data-term]'))el.onclick=()=>example(el.dataset.term)
document.querySelector('form').onsubmit=e=>{e.preventDefault();if(initialized)perform(simple)}
for(const key of ['free','access','path'])$(key).onchange=()=>{if(initialized)perform(simple)}

async function load(name){
  const response=await fetch(name)
  if(!response.ok)throw Error(name+' returned HTTP '+response.status)
  return response
}
async function boot(){
  status('Preparing WebAssembly…')
  if(!crossOriginIsolated){
    if(!navigator.serviceWorker||sessionStorage.getItem('isolating')){
      sessionStorage.removeItem('isolating')
      throw Error('Isolation unavailable. Open the standalone HTTPS page in Chrome with service workers enabled and restart.')
    }
    await navigator.serviceWorker.register('./isolate.js',{scope:'./'})
    await navigator.serviceWorker.ready
    sessionStorage.setItem('isolating','1')
    location.reload()
    return
  }
  sessionStorage.removeItem('isolating')
  status('Loading runtime…')
  const {default:createModule}=await import('./javabox-direct.mjs')
  original=await (await load('venues.json')).json()
  launcher=await (await load('Launch.java')).text()
  const jar=await (await load('Lite.jar')).arrayBuffer()
  vm=await createModule({print:output,printErr:log,onExit:()=>fail(Error('JVM exited')),onAbort:()=>fail(Error('WebAssembly aborted'))})
  vm.FS.writeFile('/tmp/program.jar',new Uint8Array(jar))
  vm.FS.writeFile('/tmp/options','\n')
  vm.ccall('jvm_enable_ring_buffer_stdin',null,[],[])
  status('Starting OpenJDK…')
  const timer=setInterval(()=>started||broken?clearInterval(timer):send('JBOX_PING'),1500)
}
boot().catch(fail)
setTimeout(()=>{if(!initialized&&!broken)fail(Error('Startup timed out. Check runtime activity and restart.'))},150000)
