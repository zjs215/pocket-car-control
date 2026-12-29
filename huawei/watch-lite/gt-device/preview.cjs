// Render the device ViewModel with local, synthetic phone messages. No network or physical controls.
const fs=require("fs"),path=require("path"),vm=require("vm"),{chromium}=require("playwright")
const out=process.argv[2]
const sample=process.env.GT_SAMPLE_CAR
if(!out)throw Error('Usage: node preview.cjs path/to/output.png [index.js]')
const code=fs.readFileSync(process.argv[3]||path.join(__dirname,'index.js'),'utf8')
const read=(val)=>typeof val==='function'?val():val
let rx,last,model,buttons={}
const api={setPackageName(o){o.complete()},setFingerprint(o){o.complete()},subscribeMsg(o){rx=o.success;rx({isRegister:true})},
  sendMsg(o){last=JSON.parse(o.message);o.success()}}
function toHTML(node,parent){
 if(!node)return ''
 let {tag,o,kids}=node
 const st={...(o.staticStyle||model.styleSheet.classSelectors[o.staticClass[0]])}
 if(o.dynamicStyle?.backgroundColor){
  const argb=o.dynamicStyle.backgroundColor()
  st.backgroundColor='#'+argb.slice(3)+argb.slice(1,3)
 }
 if(tag==='stack')return '<div class="stack">'+kids.map(kid=>toHTML(kid)).join('')+'</div>'
 const css=Object.entries(st).map(([k,v])=>k.replace(/[A-Z]/g,c=>'-'+c.toLowerCase())+':'+(typeof v==='number'?(/color/i.test(k)?'#'+v.toString(16).padStart(6,'0'):v+'px'):v)).join(';')
 const fn=o.onBubbleEvents?.click||parent
 if(tag==='image'){
  let src=read(o.attrs.src)
  const localCar=sample&&src==='internal://app/pcc_car_demoPhoto123.png'
  if(!localCar&&!/^common\/[a-zA-Z0-9/_-]+\.(png|jpg)$/.test(src))throw Error('Bad image path')
  let data=fs.readFileSync(localCar?sample:path.join(__dirname,'../entry/src/main/js/MainAbility',src))
  return '<img style="'+css+'" src="data:image/'+(src.endsWith('png')?'png':'jpeg')+';base64,'+data.toString('base64')+'">'
 }
 let inner
 if(tag==='text'){
  const txt=String(read(o.attrs.value))
  if(fn)buttons[txt]=fn
  inner=txt.replaceAll('&','&amp;').replaceAll('<','&lt;')
 }else inner=(kids||[]).map(kid=>toHTML(kid,fn)).join('')
 const tile=tag==='div'&&o.onBubbleEvents?.click&&st.flexDirection==='column'&&kids?.[0]?.tag==='image'&&kids[1]?.tag==='text'
 return '<'+(tag==='text'?'span':'div')+(tile?' data-tile':'')+' style="'+css+'">'+inner+'</'+(tag==='text'?'span':'div')+'>'
}
function state(m){rx({message:JSON.stringify({v:1,type:'reply',id:last.id,...m})})}
function start(flags){
 model=vm.runInNewContext(code,{ViewModel:function(o){return Object.assign(o,o.data)},requireNative:()=>api,
  setTimeout:()=>0,clearTimeout(){},_c:(tag,o,kids)=>({tag,o,kids}),_i:(when,make)=>when()?make():null})
 model.onInit();model.onShow()
 state({type:'hello-reply'})
 let ids=['lock','find','climate','window_toggle']
 let m={brand:'DEEPAL',vehicleName:'深蓝汽车',status:'ready',lockState:'locked',mapped:ids,available:ids,
  controlDirections:{lock:'unlock',climate:'open'},controlStates:{window_toggle:'off'},vehicle:{totalKm:487,electricKm:85,electricPercent:46,fuelKm:402,motion:'已锁车',updatedLabel:'16:10'},...flags}
 state(m)
 if(m.carImageHash){
  if(last.type!=='car_image'||last.hash!==m.carImageHash)throw Error('Car photo not requested')
  state({type:'car_image_reply',hash:m.carImageHash,total:1,fileTransfer:true})
  rx({isFileType:true,file:'pcc_car_demoPhoto123.png'})
 }
 return m
}
function render(label){buttons={};return '<section><article>'+toHTML(model.render())+'</article><footer>'+label+'</footer></section>'}
async function main(){
 const browser=await chromium.launch({executablePath:process.env.CHROME_BIN||undefined})
 try{
 const photo=sample?{carImageHash:'demoPhoto123'}:{}
 const dual={...photo,bandDisplay:{twoPage:true}}
 const open={controlStates:{window_toggle:'on'}}
 const page=await browser.newPage({deviceScaleFactor:1})
 let screens=0
 async function check(rows,filename,size=454){
  await page.setViewportSize({width:rows.length*(size+36)+12,height:size+100})
  await page.setContent(`<!doctype html><meta charset="utf-8"><style>
   *{box-sizing:border-box;flex-shrink:0} body,div,span,article{display:flex}
   body{background:#e9eff5;align-items:center;justify-content:space-around;margin:24px 6px 0;font:20px "Microsoft YaHei UI","Microsoft YaHei",sans-serif;color:#24394e}
   span,article{justify-content:center;align-items:center;white-space:nowrap}
   .stack{width:454px;height:454px;position:relative}
   .stack>*{position:absolute;top:0;left:0}
   section{text-align:center}footer{margin-top:18px;font-weight:600}
   article{height:${size}px;width:${size}px;border-radius:50%;overflow:hidden;background:#000}
   img{object-fit:contain}
  </style>`+rows.join(''))
  await page.evaluate(()=>document.fonts.ready)
  const alignment=await page.evaluate(()=>[...document.querySelectorAll('article')].flatMap(dial=>{
   const label=dial.nextElementSibling.innerText,rect=dial.getBoundingClientRect()
   const center=rect.x+rect.width/2,issues=[]
   const layer=dial.querySelector('.stack > :last-child')?.getBoundingClientRect()
   if(layer&&Math.abs(layer.x+layer.width/2-center)>0.5)issues.push(label+' offset '+(layer.x+layer.width/2-center)+'px')
   const t=[...dial.querySelectorAll('[data-tile]')].map(el=>el.getBoundingClientRect())
   if(t.length===4){
    if(t.some(r=>r.width!==t[0].width||r.height!==t[0].height))issues.push(label+' widths '+t.map(r=>r.width))
    if(t[0].x!==t[2].x||t[1].x!==t[3].x||Math.abs((t[0].left+t[1].right)/2-center)>0.5)issues.push(label+' columns')
   }
   return issues
  }))
  if(alignment.length)throw Error('Dial alignment: '+alignment.join(', '))
  const bad=await page.evaluate(()=>[...document.querySelectorAll('article span,article img')].filter(el=>{
   const r=el.getBoundingClientRect(),c=el.closest('article').getBoundingClientRect()
   let w=r.width,h=r.height
   if(el.tagName==='IMG'&&r.width===454)return false
   if(el.tagName==='IMG'&&el.naturalWidth>0){
    const scale=Math.min(r.width/el.naturalWidth,r.height/el.naturalHeight)
    w=el.naturalWidth*scale;h=el.naturalHeight*scale
   }
   if(el.tagName==='SPAN'){
    const range=document.createRange();range.selectNodeContents(el);w=range.getBoundingClientRect().width
   }
   const x=Math.abs(r.x+r.width/2-(c.x+c.width/2))+w/2,y=Math.abs(r.y+r.height/2-(c.y+c.height/2))+h/2
   return Math.hypot(x,y)>c.width/2||el.scrollWidth>el.clientWidth
  }).map(el=>(el.closest('section').querySelector('footer').innerText)+' '+(el.innerText||'img '+el.width+'x'+el.height)))
  if(bad.length)throw Error('Round bounds: '+bad.join(', '))
  if(filename)await page.screenshot({path:filename})
  screens+=rows.length
 }
 let rows=[]
 for(const variant of ['day','night']){
  start({...open,theme:{themeId:'ridge',variant}})
  rows.push(render('单屏 · '+(variant==='day'?'日景':'夜景')))
 }
 start({...photo,...open,theme:{themeId:'ridge',variant:'night'}})
 rows.push(render('单屏 · 车图'))
 await check(rows,out.replace(/\.png$/i,'-single.png'))
 await check(rows,null,466)
 rows=[]
 start(dual)
 rows.push(render('双页 · 车况'))
 model.swipe({direction:'up'})
 rows.push(render('双页 · 车控'))
 start({...dual,...open});model.flip()
 rows.push(render('车窗开启时'))
 start({...photo,...open});rows.push(render('单屏 · 车窗开启时'))
 await check(rows,out)
 rows=[]
 const m=start(dual);model.flip()
 render('');buttons['切换车窗'].call(model);state(m)
 if(last.type!=='prepare'||last.action!=='window_toggle'||last.controlDirection)throw Error('Bad window request')
 state({status:'confirm',action:'window_toggle',token:'0'.repeat(36),message:'切换车窗'})
 rows.push(render('操作确认'))
 for(const variant of ['day','night']){
  start({...dual,theme:{themeId:'city',variant}});model.flip()
  rows.push(render('双页 · '+(variant==='day'?'日景':'夜景')))
 }
 await check(rows,out.replace(/\.png$/i,'-themes.png'))
 for(const scale of ['S','M','L']){
  for(let n=1;n<=5;n++){
   rows=[]
   const ids=['lock','find','climate','window_toggle','trunk'].slice(0,n)
   const flags={dial:{scale},mapped:ids,available:ids}
   start({...dual,...flags});model.flip();rows.push(render(n+' 键 · 双页 '+scale))
   start({...photo,...flags});rows.push(render(n+' 键 · 单屏 '+scale))
   start(flags);rows.push(render(n+' 键 · 无车图 '+scale))
   start({...flags,...photo,dial:{scale,settings:false},theme:{themeId:'city',variant:'night'}});rows.push(render(n+' 键 · 隐藏设置 '+scale))
   await check(rows)
   await check(rows,null,466)
  }
 }
 rows=[]
 for(const flags of [{},{...open},{...open,controlDirections:{lock:'unlock',climate:'close'}},{controlDirections:{lock:'lock',climate:'open'},lockState:'unlocked'}]){
  start({...dual,...flags});model.flip()
  rows.push(render(['初始','车窗开启','车窗与空调开启','车门未锁'][rows.length]))
 }
 await check(rows,out.replace(/\.png$/i,'-states.png'))
 console.log('Round text and icons fit',screens,'screens')
 }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
