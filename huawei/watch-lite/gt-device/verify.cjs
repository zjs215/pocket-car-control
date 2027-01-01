const vm=require('vm'),fs=require('fs'),assert=require('assert/strict'),fxAll=require('../../../protocol/band-message-v1-fixtures.json'),fx=fxAll.phoneMessages,prepAllowed=Object.fromEntries(fxAll.actions.map(a=>[a.id,a.prepareDirections||[]]))
const cases=['normal','backup','fail','hide','timeout','late','statusfail','probe','missing','blocked','subfail','noack','duplicate','wrongid','empty','silent','version','delay','redact','execute','cancel','expired','hidden','stale','unknown','cache','change','guard','pending','switch','refresh','duplicateAck','timeoutExec','badToken','wrongAction','otherVehicle','replay','legacy','otherMode','denied','loading','busy','cacheReply','noMapped','noAvailable','readOnly','deepal','stateless','complete','noTitle','dual','slots','refreshDone','refreshLost','refreshBothLost','refreshSendFail','refreshCancel','refreshCache','refreshBlocked','resumed','staleBlock','checkMode','longPress','refreshEmpty','confirmMode','themeDay','themeNight','themeUnknown','themeSchedule','reordered','configPush','photo','photoName','photoUri','photoData','photoFirst','photoLocal','photoControl','photoRefresh','photoUnsafe','photoRefused','photoGuard','photoLost','photoOff','photoDisabled','photoLate','photoDual','photoError','photoSwitch','photoRemoved','photoFail','winOpen','winClosed','winNoChange','winChange','winCached','winLost','winOther','winConfirm','winHidden','winBusy','winUnknown','winSameTime','winRepeat','winDual','winDualStale','grid1','grid2','grid3','grid4','grid5','gridNoSettings','gridLarge','gridSame','gridHidden','pollChange','pollUnchanged','pollHide','pollControl','pollRefresh','pollSettings','pollTimeout','pollVehicle','pollConfirm','pollBusy','pollConflict','pollUnknown','pollDual','pollFlip']
cases.push('pollLoseState','winClosedUnknown','bydUnlock','bydLockDirect','bydLockConfirmIcon','singleUnlockedConfirm','dualDirUnlock','landianCompanion','lynkSlots','blindLock','directionalTrunk','hiddenUnlock','pureFuelAndTwoWheel','longPressDirect','liveReplyNoReload')
for (let mode of cases){
let cb,frames=[],timers=new Map(),seq=0,certs=[],pkg='com.otrong.carcontrol.phone',old=[]
function tick(ms){for(let [k,v] of [...timers])if(v.ms===ms){timers.delete(k);v.f()}}
let api={
detect(o){assert.equal(o.bundleName,pkg);if(mode==='probe')o.fail({data:{code:'207'}});else if(mode!=='blocked')o.success()},
getWearEngineVersion(o){if(mode!=='version')o.complete('5.0.2.402')},
setPackageName(o){assert.equal(o.appName,pkg);o.complete()},
setFingerprint(o){assert.equal(o.appName,pkg);certs.push(o.appCert);o.complete()},
subscribeMsg(o){cb=o.success;if(mode==='subfail'&&certs.length===1)return o.fail();if(mode==='empty')cb();else if(!['late','noack','delay'].includes(mode))cb({isRegister:true})},
unsubscribeMsg(){},
sendMsg(o){assert.equal(o.bundleName,pkg);assert.equal(o.deviceId,'remote');assert.equal(o.abilityName,'');let m=JSON.parse(o.message);frames.push(m);assert.ok(['hello','status','refresh','switch_vehicle','prepare','cancel','execute','car_image'].includes(m.type));if(m.type==='prepare'&&m.controlDirection!==undefined)assert.ok((prepAllowed[m.action]||[]).includes(m.controlDirection),mode+' illegal prepare controlDirection '+m.action+':'+m.controlDirection);if(mode==='photoFail'&&m.type==='car_image')o.fail(206);else if(mode==='refreshSendFail'&&m.type==='refresh')o.fail(206);else if(mode==='redact')o.fail('private test text');else if(mode==='fail'||mode==='backup'&&frames.length===1||mode==='statusfail'&&m.type==='status')o.fail('redacted',206);else if(mode!=='silent')o.success()}}
if(mode==='missing')delete api.detect
let now=100000;let model=vm.runInNewContext(fs.readFileSync(process.argv[2]||require('path').join(__dirname,'index.js'),'utf8'),{Date:class extends Date{static now(){return now}},ViewModel:function(o){return Object.assign(o,o.data)},_c:(tag,o,kids)=>({tag,o,kids}),_i:(when,make)=>when()?make():null,requireNative:n=>n==='system.file'?{access(o){if(mode==='photoLocal')o.success();else o.fail()}}:api,setTimeout(f,ms){assert.equal(timers.size,0);timers.set(++seq,{f,ms});return seq},clearTimeout(k){if(timers.has(k))old.push(timers.get(k).f);timers.delete(k)}})
model.onInit();model.onShow();model.sync();model.sync();tick(800);tick(1500)
if(mode==='delay')cb({isRegister:true})
tick(2000)
if(['late','duplicate'].includes(mode))cb({isRegister:true})
for(let f of old.slice())f()
assert.equal(frames.length,mode==='subfail'?0:1);assert.ok(certs[0].startsWith('5121'))
let first=cb
if(mode==='hide'){model.onHide();tick(8000);tick(1100);first({isRegister:true});assert.equal(frames.length,1);continue}
if(['timeout','silent'].includes(mode))tick(8000)
tick(1100)
if(certs.length===2){assert.notEqual(certs[0],certs[1]);first({isRegister:true});first({message:'invalid'});assert.equal(frames.length,mode==='subfail'?1:2)}
if(['fail','redact','timeout','silent'].includes(mode)){
 tick(8000);assert.equal(model.line,'连接失败，点击重试')
 assert.ok(!draw().lines.some(t=>/握手|重新同步|private/.test(t)));continue
}
if(mode==='wrongid'){cb({message:JSON.stringify({...fx.helloReply,id:'stale'})});assert.equal(frames.length,1)}
assert.equal(frames.at(-1).bandApp,'0.1.20');assert.equal(frames.at(-1).minPhoneApp,'0.1.14')
cb({message:JSON.stringify({...fx.helloReply,id:frames.at(-1).id})})
assert.equal(frames.at(-1).type,'status')
if(mode==='statusfail'){assert.equal(model.line,'连接失败，点击重试');continue}
assert.ok(!draw().lines.some(t=>/握手|重新同步|探测|订阅/.test(t)))
const m=structuredClone(mode==='switch'?fx.statusMultiVehicleMixed.payload:fx.statusReadyHybrid.payload)
// HuaweiStateFields removes mode even for a live status reply.
if(mode!=='legacy') delete m.mode
if(mode.startsWith('theme'))m.theme={themeId:mode==='themeUnknown'?'unknown':'city',variant:mode==='themeDay'?'day':'night',mode:mode==='themeSchedule'?'schedule':'fixed',dayStartMinute:360,nightStartMinute:1080}
if(mode==='reordered')m.mapped=['trunk','find','lock','lock','climate']
if(mode==='cache')m.vehicleCached=true
if(mode.startsWith('photo')){
 m.carImageHash=mode==='photoUnsafe'?'../malicious':'Abcd_22-v345'
 if(mode==='photoOff')m.dial={car:'off'}
 if(mode==='photoDisabled')m.noCarImage=true
 if(mode==='photoGuard')m.vehicleGuard='tier3'
 if(mode==='photoDual')m.bandDisplay={twoPage:true}
}
if(mode==='longPress')m.trigger='long_press'
if(mode==='guard')m.vehicleGuard='tier3_confirm'
if(mode==='pending')m.controlPending=true
if(mode==='unknown'){m.available=['lock'];m.controlDirections={}}
if(mode==='otherMode')m.mode='demo'
if(mode==='denied')m.blocked={lock:'手机禁止操作'}
if(mode==='loading')m.controlStates={lock:'loading'}
if(mode==='busy')m.phoneConfirmation=true
if(mode==='cacheReply')m.status='cached'
if(mode==='noMapped')m.mapped=[]
if(mode==='noAvailable')m.available=[]
if(mode==='readOnly')m.brandControls=false
if(mode==='noTitle')m.dial={settings:false,title:false,hero:'elec_pct',bars:false}
if(mode==='dual')m.bandDisplay={twoPage:true}
if(mode==='slots')m.mapped=m.available=['lock','climate','window_vent','trunk','find']
if(mode.startsWith('byd')){
 m.brand='BYD';m.brandName='比亚迪';m.vehicleName='秦L DM-i';m.vehicleId='byd-1';m.lockState=''
 m.mapped=m.available=['unlock','lock','climate','find']
 m.controlDirections={lock:'lock',climate:'open'}
 m.controlLabels={lock:'上锁',climate:'开空调',find:'鸣笛'}
}
if(mode==='singleUnlockedConfirm'){
 m.lockState='unlocked';m.mapped=m.available=['lock','climate']
 m.controlDirections={lock:'lock',climate:'open'}
}
if(mode==='dualDirUnlock'){
 m.brand='XPENG';m.brandName='小鹏汽车';m.vehicleName='小鹏 P7';m.vehicleId='xp-1';m.lockState=''
 m.mapped=m.available=['unlock','lock','climate','trunk']
 m.controlDirections={unlock:'unlock',lock:'lock',climate:'open'}
}
if(mode==='landianCompanion'){
 m.brand='LANDIAN';m.brandName='赛力斯蓝电';m.vehicleName='蓝电 E5';m.vehicleId='ld-1';m.lockState='unlocked'
 m.mapped=m.available=['climate','lock','window_open','find','li_left']
 m.controlDirections={climate:'open',lock:'lock',window_open:'open'}
 m.tapActions=['li_left'];m.controlLabels={find:'闪灯',li_left:'鸣笛'};m.dial={slots:5}
}
if(mode==='lynkSlots'){
 m.brand='LYNKCO';m.brandName='领克';m.vehicleName='领克 08';m.vehicleId='lk-1';m.lockState=''
 m.mapped=['lynk_unlock','lynk_window','lynk_kjck','lynk_ccqk']
 m.available=['lynk_unlock','lynk_window','lynk_kjck']
 m.controlDirections={lynk_unlock:'open',lynk_kjck:'unlock'}
 m.controlLabels={lynk_unlock:'车窗',lynk_window:'寻车',lynk_kjck:'解锁',lynk_ccqk:'功能4'}
 m.controlStates={lynk_ccqk:'unknown'}
}
if(mode==='blindLock'){
 m.lockState='';m.mapped=m.available=['lock','find'];m.controlDirections={}
}
if(mode==='directionalTrunk'){
 m.brand='BYD';m.brandName='比亚迪';m.vehicleName='海狮07EV';m.vehicleId='byd-2';m.lockState=''
 m.mapped=m.available=['unlock','lock','trunk','li_frunk']
 m.controlDirections={lock:'lock',trunk:'open',li_frunk:'close'}
 m.tapActions=['li_frunk']
 m.controlLabels={lock:'上锁',trunk:'开后备箱',li_frunk:'关后备箱'}
}
if(mode==='hiddenUnlock'){
 m.brand='BYD';m.brandName='比亚迪';m.vehicleName='宋PLUS';m.vehicleId='byd-3';m.lockState=''
 m.mapped=['lock','climate'];m.available=['unlock','lock','climate']
 m.controlDirections={lock:'lock',climate:'open'};m.controlLabels={lock:'上锁',climate:'开空调'}
}
if(mode==='pureFuelAndTwoWheel'){
 m.brand='VW';m.brandName='大众';m.vehicleName='迈腾';m.vehicleId='vw-1';m.lockState='locked'
 m.vehicle={fuelKm:610,fuelPercent:78,motion:'状态未知',updatedLabel:'10:28'}
 m.mapped=m.available=['lock','find']
}
if(mode==='longPressDirect'){
 m.trigger='long_press';m.vehicleId='gal-lp-1'
}

if(mode.startsWith('win')||mode==='deepal'||mode==='stateless'||mode==='complete'){
 m.brand='DEEPAL';m.vehicleName='深蓝汽车';m.vehicleId='deepal-test'
 m.mapped=m.available=['lock','climate','window_toggle','trunk']
 m.vehicle={totalKm:487,electricKm:85,electricPercent:46,fuelKm:402,motion:'已锁车',updatedLabel:'13:37'}
 if(mode==='stateless'){delete m.controlDirections.climate;m.tapActions=['climate']}
}
if(mode.startsWith('poll')){
 m.brand='DEEPAL';m.vehicleName='深蓝汽车';m.vehicleId='test'
 m.mapped=m.available=['lock','find','climate','window_toggle']
 m.controlStates={window_toggle:'off'}
 if(mode==='pollDual'||mode==='pollFlip')m.bandDisplay={twoPage:true}
}
if(mode.startsWith('win'))m.controlStates={window_toggle:mode.startsWith('winClosed')?'on':'off'}
if(mode.startsWith('winDual')||mode.startsWith('grid'))m.bandDisplay={twoPage:true}
if(mode.startsWith('grid')){
 let n=Number(mode.slice(-1))||4
 m.available=m.mapped=['lock','find','climate','window_toggle','trunk'].slice(0,n)
 m.controlStates={window_toggle:'off'}
 m.dial={settings:mode!=='gridNoSettings',scale:mode==='gridLarge'?'L':'M'}
}
function reply(obj){cb({message:JSON.stringify({...obj,id:frames.at(-1).id})})}
function draw(){
 let lines=[],pics=[],taps={},tiles=[],colors={},rows=[]
 function visit(node,parent){
  if(!node)return
  let {tag,o,kids}=node,attrs=o.attrs||{},fn=o.onBubbleEvents?.click||parent
  if(tag==='stack'){
   const content=kids.at(-1).o.staticStyle
   assert.equal(content.width,o.staticStyle.width,mode+' theme layer width')
   assert.equal(content.height,o.staticStyle.height,mode+' theme layer height')
  }
  if(tag==='div'&&o.onBubbleEvents?.click&&kids?.[0]?.tag==='image'&&kids[1]?.tag==='text'){
   const value=kids[1].o.attrs.value
   if(typeof value==='string'&&value!=='设置'&&o.staticStyle.flexDirection==='column'){
    tiles.push([value,o.staticStyle.width,o.staticStyle.height]);colors[value]=o.staticStyle.backgroundColor
   }
  }
  if(tag==='div'&&kids?.[0]?.o?.staticStyle?.flexDirection==='column'&&kids[0].kids?.[0]?.tag==='image'&&kids[0].kids[1]?.tag==='text'&&o.staticStyle.flexDirection==='row')rows.push(kids.filter(k=>k?.kids?.length).length)
  if(tag==='text'){
   let t=typeof attrs.value==='function'?attrs.value():attrs.value
   lines.push(t); if(fn)taps[t]=fn
  }else if(tag==='image'){pics.push(attrs.src);if(fn)taps[attrs.src]=fn}
  else for(let kid of kids||[])visit(kid,fn)
 }
 visit(model.render())
 if(tiles.length===4)assert.equal(new Set(tiles.map(t=>t.slice(1).join('x'))).size,1,mode+' unequal 2x2 buttons')
 return {lines,pics,taps,tiles,colors,rows}
}
function tap(title){let ui=draw();assert.ok(ui.taps[title],mode+' missing '+title+' in '+ui.lines);ui.taps[title].call(model)}
let s=JSON.stringify({...m,id:frames.at(-1).id})
for(let i of [1,1,0])cb({message:JSON.stringify({_hwf:1,m:'test',i,n:2,d:i?s.slice(130):s.slice(0,130)})})
let ui=draw()
if(mode.startsWith('byd')){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['解锁','上锁','开空调','鸣笛'])
 assert.equal(ui.colors['解锁'],0x172639);assert.equal(ui.colors['上锁'],0x172639)
 const tilePics=ui.pics.filter(p=>p.includes('lock'))
 assert.deepEqual(tilePics,['common/images/lock-open.png','common/images/lock.png'])
 if(mode==='bydUnlock'){
  tap('解锁');assert.equal(frames.at(-1).type,'status');reply(m)
  assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'unlock');assert.equal(frames.at(-1).controlDirection,undefined)
  reply({v:1,type:'reply',status:'confirm',action:'unlock',token:'1'.repeat(36),confirmationRequired:true,message:'确认解锁？'})
  assert.ok(draw().pics.includes('common/images/lock-open.png'))
  now+=500;tap('确认执行');assert.equal(frames.at(-1).type,'execute');assert.equal(frames.at(-1).action,'unlock')
  reply(fx.executeAckDispatched);assert.equal(model.line,'同步中…')
  tick(1300);assert.equal(frames.at(-1).type,'status');reply(m)
  assert.equal([...timers.values()][0]?.ms,12000);continue
 }
 if(mode==='bydLockDirect'){
  tap('上锁');assert.equal(frames.at(-1).type,'status');reply(m)
  assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'lock');assert.equal(frames.at(-1).controlDirection,'lock')
  reply({v:1,type:'reply',status:'confirm',action:'lock',token:'2'.repeat(36),confirmationRequired:false,message:'上锁'})
  assert.ok(!draw().taps['确认执行']);assert.equal(frames.at(-1).type,'execute');assert.equal(frames.at(-1).action,'lock')
  reply(fx.executeAckDispatched);tick(1300);assert.equal(frames.at(-1).type,'status');reply(m)
  assert.equal([...timers.values()][0]?.ms,12000);continue
 }
 if(mode==='bydLockConfirmIcon'){
  tap('上锁');reply(m);assert.equal(frames.at(-1).type,'prepare')
  reply({v:1,type:'reply',status:'confirm',action:'lock',token:'3'.repeat(36),confirmationRequired:true,message:'确认上锁？'})
  assert.ok(draw().pics.includes('common/images/lock.png'));assert.ok(!draw().pics.includes('common/images/lock-open.png'))
  tap('取消');assert.equal(frames.at(-1).type,'cancel');continue
 }
}
if(mode==='singleUnlockedConfirm'){
 assert.equal(ui.colors['上锁'],0x1862e8);assert.ok(ui.pics.includes('common/images/lock-open.png'))
 tap('上锁');reply(m);assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).controlDirection,'lock')
 reply({v:1,type:'reply',status:'confirm',action:'lock',token:'4'.repeat(36),confirmationRequired:true,message:'确认上锁？'})
 assert.ok(draw().pics.includes('common/images/lock-open.png'));tap('取消');continue
}
if(mode==='dualDirUnlock'){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['解锁','上锁','开空调','后备箱'])
 assert.equal(ui.colors['上锁'],0x172639)
 tap('解锁');reply(m);assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'unlock');assert.equal(frames.at(-1).controlDirection,undefined)
 reply({v:1,type:'reply',status:'confirm',action:'unlock',token:'5'.repeat(36),confirmationRequired:false})
 assert.equal(frames.at(-1).type,'execute');reply(fx.executeAckDispatched);tick(1300);reply(m)
 assert.equal([...timers.values()][0]?.ms,12000);continue
}
if(mode==='landianCompanion'){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['开空调','上锁','窗全开','闪灯','鸣笛'])
 assert.equal(ui.colors['上锁'],0x1862e8)
 assert.equal(ui.pics.filter(p=>p==='common/images/find.png').length,2)
 tap('鸣笛');reply(m);assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'li_left');assert.equal(frames.at(-1).controlDirection,undefined);continue
}
if(mode==='lynkSlots'){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['车窗','寻车','解锁','功能4'])
 assert.equal(ui.colors['功能4'],0x162235)
 tap('功能4');assert.equal(frames.length,2)
 tap('解锁');reply(m);assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'lynk_kjck');assert.equal(frames.at(-1).controlDirection,undefined);continue
}
if(mode==='blindLock'){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['车锁','寻车'])
 assert.equal(ui.colors['车锁'],0x172639)
 tap('车锁');reply(m);assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'lock');assert.equal(frames.at(-1).controlDirection,undefined);continue
}
if(mode==='directionalTrunk'){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['解锁','上锁','开后备箱','关后备箱'])
 assert.equal(ui.colors['开后备箱'],0x172639);assert.equal(ui.colors['关后备箱'],0x1862e8)
 tap('开后备箱');reply(m)
 assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'trunk');assert.equal(frames.at(-1).controlDirection,undefined)
 reply({v:1,type:'reply',status:'confirm',action:'trunk',token:'6'.repeat(36),confirmationRequired:false,controlDirections:{trunk:'open'}})
 assert.equal(frames.at(-1).type,'execute');assert.equal(frames.at(-1).vehicleId,'byd-2')
 reply(fx.executeAckDispatched);tick(1300);reply(m)
 assert.equal([...timers.values()][0]?.ms,12000)
 tap('关后备箱');reply(m)
 assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).action,'li_frunk');assert.equal(frames.at(-1).controlDirection,undefined);continue
}
if(mode==='hiddenUnlock'){
 assert.deepEqual(ui.tiles.map(t=>t[0]),['上锁','开空调'])
 assert.equal(ui.colors['上锁'],0x172639)
 assert.ok(ui.pics.includes('common/images/lock.png'));assert.ok(!ui.pics.includes('common/images/lock-open.png'));continue
}
if(mode==='pureFuelAndTwoWheel'){
 assert.ok(ui.lines.includes('续航 610km'));assert.ok(ui.lines.includes('已锁车'));assert.ok(!ui.lines.includes('状态未知'))
 assert.ok(ui.pics.includes('common/images/energy-fuel.png'))
 tap('10:28');reply({...m,vehicleType:'two_wheel',mapped:['trunk'],available:['trunk'],controlDirections:{trunk:'close'},dial:{meta:'min'},vehicle:{electricKm:66,electricPercent:82,fuelKm:300,fuelPercent:50,motion:'已锁车',updatedLabel:'10:30'}})
 let tw=draw()
 assert.ok(tw.lines.includes('续航 66km'));assert.ok(tw.tiles.some(t=>t[0]==='关座桶'))
 assert.ok(!tw.pics.includes('common/images/energy-fuel.png'));assert.ok(!tw.lines.includes('已锁车'));continue
}
if(mode==='longPressDirect'){
 let held=false
 function holdUnlock(node){if(!node||held)return;if(node.o?.onBubbleEvents?.longpress&&node.kids?.[1]?.o?.attrs?.value==='解锁'){held=true;node.o.onBubbleEvents.longpress.call(model);return}for(let k of node.kids||[])holdUnlock(k)}
 holdUnlock(model.render());assert.ok(held)
 assert.equal(frames.at(-1).type,'status');reply(m)
 assert.equal(frames.at(-1).type,'prepare')
 reply({v:1,type:'reply',status:'confirm',action:'lock',token:'7'.repeat(36),confirmationRequired:true,message:'确认解锁？'})
 assert.ok(!draw().taps['确认执行'])
 assert.equal(frames.at(-1).type,'execute');assert.equal(frames.at(-1).vehicleId,'gal-lp-1');continue
}
if(mode==='liveReplyNoReload'){
 tap('解锁');reply({...m,controlDirections:{lock:'lock'}})
 assert.equal(model.line,'状态变化，点此重读')
 tap('10:28');assert.equal(frames.at(-1).type,'refresh');continue
}

if(mode.startsWith('poll')){
 const changed={...m,controlStates:{window_toggle:'on'},controlDirections:{lock:'lock',climate:'close'},lockState:'unlocked'}
 if(mode==='pollDual')model.flip()
 const before=draw(),initial=model.scene
 if(mode==='pollHide'){model.onHide();tick(12000);assert.equal(frames.length,2);assert.equal(timers.size,0);continue}
 if(mode==='pollConfirm'){
  tap('空调');reply(m);assert.equal(frames.at(-1).controlDirection,'open')
  reply({v:1,type:'reply',status:'confirm',action:'climate',token:'0'.repeat(36),message:'开空调'})
  assert.ok(draw().lines.includes('开空调'));tick(12000)
  assert.equal(frames.at(-1).type,'cancel');continue
 }
 tick(12000);const poll=frames.at(-1)
 assert.equal(poll.type,'status');assert.ok(poll.id.startsWith('poll_'));assert.deepEqual(draw().lines,before.lines)
 const late=()=>cb({message:JSON.stringify({...changed,id:poll.id})})
 if(mode==='pollControl'||mode==='pollRefresh'){
  tap(mode==='pollControl'?'空调':'10:28');late()
  assert.equal(frames.at(-1).type,mode==='pollControl'?'status':'refresh');assert.notEqual(frames.at(-1).id,poll.id)
  reply(m);if(mode==='pollControl')assert.equal(frames.at(-1).controlDirection,'open')
  continue
 }
 if(mode==='pollSettings'){tap('设置');late();tick(12000);assert.ok(draw().lines.includes('穿戴设置'));assert.equal(frames.length,3);continue}
 if(mode==='pollFlip'){model.swipe({direction:'up'});late();assert.ok(draw().lines.includes('解锁'));continue}
 if(mode==='pollTimeout'){tick(5000);tick(12000);assert.equal(frames.length,4);assert.equal(frames.at(-1).type,'status');late();assert.equal(model.scene,initial);continue}
 if(mode==='pollUnchanged'){reply(m);assert.equal(model.scene,initial);tick(12000);assert.equal(frames.length,4);continue}
 if(mode==='pollVehicle'){reply({...changed,vehicleId:'other'});assert.equal(draw().colors['切换车窗'],0x172639);continue}
 if(mode==='pollBusy')changed.controlStates.window_toggle='loading'
 if(mode==='pollUnknown')delete changed.controlStates.window_toggle
 if(mode==='pollConflict')changed.controlStates.climate='off'
 reply(changed)
 const ui=draw()
 assert.ok(ui.lines.includes('上锁')&&ui.lines.includes('空调')&&ui.lines.includes('切换车窗'))
 assert.equal(ui.colors['切换车窗']===0x1862e8,!['pollBusy','pollUnknown'].includes(mode))
 assert.equal(ui.colors['空调']===0x1862e8,mode!=='pollConflict')
 assert.equal(frames.length,3)
 if(mode==='pollConflict'){tap('空调');assert.equal(frames.length,3)}
 if(mode==='pollLoseState'){
  // A fresh snapshot without trustworthy window evidence clears a previous highlight.
  tick(12000);assert.equal(frames.at(-1).type,'status')
  reply({...changed,controlStates:{}})
  assert.equal(draw().colors['切换车窗'],0x172639)
  tick(12000);reply(changed);assert.equal(draw().colors['切换车窗'],0x1862e8)
  assert.ok(frames.slice(2).every(f=>f.type==='status'))
 }
 if(mode==='pollChange'){tap('空调');reply(changed);assert.equal(frames.at(-1).controlDirection,'close')}
 continue
}
if(mode.startsWith('grid')){
 assert.ok(!ui.taps['设置']&&!ui.taps['车控']&&!ui.taps['10:28'])
 tap('common/images/chevron-down.png')
 let controls=draw(),n=m.mapped.length
 assert.equal(controls.tiles.length,n)
 assert.deepEqual(controls.rows,[[1],[2],[3],[2,2],[3,2]][n-1])
 assert.equal(new Set(controls.tiles.map(t=>t.slice(1).join('x'))).size,1)
 assert.deepEqual(controls.lines,['10:28',...['解锁','寻车','开空调','切换车窗','后备箱'].slice(0,n),...(m.dial.settings?['设置']:[])])
 if(mode==='gridHidden'){
  model.onHide();model.onShow();reply(fx.helloReply);reply(m);assert.deepEqual(draw().lines,controls.lines)
 }
 if(mode==='gridSame'){
  tap('10:28');assert.ok(draw().lines.includes('正在刷新…'));reply({...m,status:'cached',message:'卡片已回传，车况时间仍为 10:28'})
  tick(2800);assert.ok(draw().lines.includes('10:28'));assert.ok(!draw().lines.includes('车况时间未变'))
 }
 model.swipe({direction:'down'});assert.ok(!draw().taps['解锁'])
 continue
}
if(mode.startsWith('win')){
 if(mode.startsWith('winDual')){model.flip();ui=draw()}
 const close=mode.startsWith('winClosed'),label='切换车窗'
 const active=()=>draw().colors[label]===0x1862e8
 const stable=()=>{const lines=draw().lines;assert.ok(lines.includes(label));assert.ok(!lines.some(t=>/车窗已|待核实|核对车窗|卡片报|车窗核对/.test(t)))}
 stable();assert.equal(active(),close)
 const updated={...m,controlStates:{window_toggle:close?'off':'on'}}
 assert.ok(ui.lines.includes(label))
 if(mode==='winSameTime'){
  tap('13:37');reply({...m,status:'cached',message:'卡片已回传，车况时间仍为 13:37'})
  assert.ok(draw().lines.includes('车况时间未变'));stable();assert.ok(!active());continue
 }
 tap(label);reply(mode==='winChange'?updated:m)
 if(mode==='winChange'){assert.ok(!frames.some(x=>x.type==='prepare'));continue}
 assert.equal(frames.at(-1).action,'window_toggle');assert.equal(frames.at(-1).controlDirection,undefined)
 reply({v:1,type:'reply',status:'confirm',action:'window_toggle',token:'0'.repeat(36),
  controlStates:mode==='winConfirm'?updated.controlStates:m.controlStates,message:'切换车窗'})
 if(mode==='winConfirm'){assert.ok(!draw().taps['确认执行']);continue}
 assert.equal(draw().lines.filter(t=>t==='切换车窗').length,1)
 now+=500;tap('确认执行');assert.equal(frames.at(-1).type,'execute')
 assert.ok(!draw().taps['确认执行'])
 reply(fx.executeAckDispatched);reply(fx.executeAckDispatched)
 stable();assert.ok(!active());assert.ok(draw().lines.includes('同步中…'))
 if(mode==='winHidden'){model.onHide();tick(1300);assert.equal(frames.at(-1).type,'execute');continue}
 tap(label);model.ok();tick(1300)
 assert.equal(frames.at(-1).type,'status')
 if(mode==='winLost')tick(5000)
 else if(mode==='winOther'){reply({...updated,vehicleId:'switched'});assert.ok(!active())}
 else if(['winNoChange','winCached','winBusy','winUnknown','winClosedUnknown','winDualStale'].includes(mode)){
  let stale=mode==='winNoChange'||mode==='winDualStale'?m:mode==='winCached'?{...updated,vehicleCached:true}:
    {...updated,controlStates:{window_toggle:mode==='winBusy'?'loading':'unknown'}}
  for(let i=0;i<3;i++){reply(stale);tick(2600)}
  assert.equal([...timers.values()][0]?.ms,12000);assert.ok(!active())
  stable();assert.ok(draw().lines.includes('13:37'));if(mode==='winDualStale')assert.deepEqual(draw().lines,ui.lines)
 }else{
  if(mode==='winRepeat'){reply(m);tick(2600)}
  reply(updated);stable();assert.equal(active(),!close);if(mode==='winDual')assert.deepEqual(draw().lines,ui.lines)
 }
 assert.equal(frames.filter(x=>x.type==='execute').length,1)
 assert.ok(!frames.some(x=>x.type==='refresh'));model.onDestroy();continue
}
assert.equal([...timers.values()][0]?.ms,12000)
if(mode.startsWith('photo')){
 const fileName='pcc_car_Abcd_22-v345.png',uri='internal://app/'+fileName
 const visible=()=>draw().pics.filter(x=>x.startsWith('internal://'))
 const file=()=>cb({isFileType:true,file:fileName})
 const frame=frames.at(-1)
 if(['photoOff','photoUnsafe','photoGuard','photoDisabled'].includes(mode)){
  assert.equal(frame.type,'status');file();assert.deepEqual(visible(),[]);continue
 }
 if(mode==='photoLocal'){
  assert.equal(frame.type,'status');assert.deepEqual(visible(),[uri]);continue
 }
 assert.equal(frame.type,'car_image');assert.equal(frame.hash,m.carImageHash);assert.equal(frame.index,0);assert.deepEqual(visible(),[])
 function ack(total){cb({message:JSON.stringify({v:1,id:frame.id,type:'car_image_reply',hash:frame.hash,total,fileTransfer:total===1,fileName})})}
 if(mode==='photoRefused'||mode==='photoLost'||mode==='photoFail'){
  if(mode==='photoRefused')ack(0)
  if(mode==='photoLost')now+=16000
  tap('设置')
  assert.ok(draw().lines.includes(mode==='photoLost'?'车图接收超时':mode==='photoFail'?'车图请求失败':'手机暂无车图'))
  tap('重新读取车图');assert.equal(frames.filter(f=>f.type==='car_image').length,2);continue
 }
 cb({isFileType:true,file:'pcc_car_oldPhoto.png'})
 cb({isFileType:true,file:'internal://app/../'+fileName})
 assert.deepEqual(visible(),[])
 if(mode==='photoRefresh'){
  tap('10:28');assert.equal(frames.at(-1).type,'refresh');ack(1);file()
  assert.equal(model.line,'正在刷新…');assert.equal(timers.size,1)
  reply({...m,status:'refreshed'});assert.deepEqual(visible(),[uri])
  assert.equal(frames.filter(f=>f.type==='car_image').length,1);continue
 }
 if(mode==='photoControl'){
  tap('解锁');ack(1);reply(m)
  assert.equal(frames.at(-1).type,'prepare')
  reply(fx.prepareConfirmReply);file();assert.ok(draw().taps['确认执行']);tap('取消')
  assert.deepEqual(visible(),[uri]);assert.equal(frames.at(-1).type,'cancel');continue
 }
 if(mode==='photoLate'){model.onHide();file();model.onShow();assert.equal(frames.at(-1).type,'hello');assert.deepEqual(visible(),[]);continue}
 if(mode!=='photoFirst')ack(1)
 assert.deepEqual(visible(),[])
 if(mode==='photoName')cb({isFileType:true,name:fileName})
 else if(mode==='photoUri')cb({isFileType:true,file:uri})
 else if(mode==='photoData')cb({type:1,data:fileName})
 else file()
 if(mode==='photoFirst')ack(1)
 assert.deepEqual(visible(),[uri]);assert.ok(draw().taps['解锁']||mode==='photoDual')
 if(mode==='photoDual'){model.flip();assert.deepEqual(visible(),[]);model.flip();assert.deepEqual(visible(),[uri]);continue}
 if(mode==='photoRemoved'){
  tap('10:28');reply({...m,noCarImage:true});file();assert.deepEqual(visible(),[]);continue
 }
 if(mode==='photoError'){
  function bad(node){if(!node)return false;if(node.o?.onBubbleEvents?.error){node.o.onBubbleEvents.error();return true}return node.kids?.some(bad)}
  assert.ok(bad(model.render()));assert.ok(draw().lines.includes('续航 682km'));assert.deepEqual(visible(),[]);continue
 }
 if(mode==='photoSwitch'){
  cb({message:JSON.stringify(fx.brandSwitchConfigPush)})
  reply({...m,vehicleName:'第二辆',vehicleId:'other',carImageHash:'nextImage123'})
  file();assert.deepEqual(visible(),[]);cb({isFileType:true,file:'pcc_car_nextImage123.png'})
  assert.deepEqual(visible(),['internal://app/pcc_car_nextImage123.png']);continue
 }
 tap('10:28');reply(m);assert.equal(frames.filter(f=>f.type==='car_image').length,1);continue
}

if(mode.startsWith('theme')){
 const bg=ui.pics.filter(s=>s.endsWith('.jpg'))
 if(mode==='themeUnknown')assert.equal(bg.length,0)
 else if(mode==='themeSchedule')assert.equal(bg.length,1)
 else assert.equal(bg[0],'common/themes/square/city-'+(mode==='themeDay'?'day':'night')+'.jpg')
 continue
}
if(mode==='reordered'){assert.deepEqual(ui.lines.filter(t=>['后备箱','寻车','解锁','开空调'].includes(t)),['后备箱','寻车','解锁','开空调']);tap('寻车');assert.equal(frames.length,2);continue}
if(mode==='configPush'){
 cb({message:JSON.stringify(fx.brandSwitchConfigPush)})
 assert.equal(frames.at(-1).type,'status')
 reply({...m,bandDisplay:{twoPage:true}});assert.ok(draw().taps['common/images/chevron-down.png']);continue
}
if(mode==='noTitle'){
 assert.ok(ui.lines.includes('续航 72%'))
 assert.ok(!ui.lines.includes('设置')&&!ui.lines.includes(m.vehicleName));continue
}
if(mode==='switch'){
 tap(m.vehicleName+' ﹀');tap('切换车辆');assert.equal(frames.at(-1).type,'switch_vehicle');assert.equal(frames.at(-1).vehicleId,m.vehicles[0].id)
 reply({...fx.statusReadyHybrid.payload,vehicleId:m.vehicles[0].id});assert.ok(draw().lines.includes('续航 682km'));continue
}
if(mode==='slots'){assert.ok(['解锁','开空调','关窗','后备箱','寻车'].every(t=>ui.taps[t]));continue}
if(mode==='dual'){
 assert.ok(ui.taps['common/images/chevron-down.png']&&!ui.taps['解锁']);tap('common/images/chevron-down.png')
 assert.ok(draw().taps['解锁']);assert.ok(!draw().taps['车况']);model.swipe({direction:'down'});model.swipe({direction:'up'});assert.ok(draw().taps['解锁']);model.swipe({direction:'down'});assert.ok(!draw().taps['解锁']);model.flip();tap('设置');tap('本次切为单屏')
 assert.ok(draw().taps['解锁']);continue
}
if(mode==='noMapped'){assert.ok(!ui.taps['解锁']);tap('重新连接');assert.equal(frames.at(-1).type,'hello');continue}
if(['unknown','cache','guard','pending','otherMode','denied','loading','busy','cacheReply','noAvailable','readOnly'].includes(mode)){
 tap(mode==='unknown'?'车锁':'解锁');assert.equal(frames.length,2);continue
}
if(mode==='deepal'||mode==='stateless'||mode==='complete'){
 assert.ok(['续航 487km','85km / 46%','402km','切换车窗','已锁车'].every(t=>ui.lines.includes(t)))
 assert.ok(ui.pics.includes('common/images/window_open.png'))
 if(mode!=='complete'){
  tap(mode==='deepal'?'切换车窗':'空调');reply(m);assert.equal(frames.at(-1).type,'prepare')
  assert.equal(frames.at(-1).action,mode==='deepal'?'window_toggle':'climate')
  assert.equal(frames.at(-1).controlDirection,undefined);continue
 }
}else{
 assert.ok(ui.lines.includes('续航 682km'));assert.ok(ui.pics.includes('common/images/energy-electric.png'))
}
if(mode.startsWith('refresh')){
 tap('10:28');let firstRefresh=frames[2];assert.equal(firstRefresh.type,'refresh')
 assert.ok(draw().lines.includes('续航 682km'));tap('解锁');assert.equal(frames.at(-1).type,mode==='refreshSendFail'?'status':'refresh')
 if(mode==='refreshCancel'){
  tap('10:28');reply(m);tick(11000);assert.equal(frames.length,3);assert.ok(draw().lines.includes('续航 682km'));continue
 }
 if(mode==='refreshLost'||mode==='refreshBothLost'||mode==='refreshSendFail'){
  tick(11000);assert.equal(frames.at(-1).type,'status')
  cb({message:JSON.stringify({...m,id:firstRefresh.id,status:'refreshed',vehicle:{totalKm:1}})})
  assert.equal(model.range,'682km')
  if(mode==='refreshBothLost'){tick(5000);assert.equal(model.range,'682km');tap('10:28');assert.equal(frames.at(-1).type,'hello')}
  else {reply({...m,vehicle:{totalKm:690}});assert.equal(model.range,'690km')}
  assert.equal(frames.filter(x=>x.type==='refresh').length,1);continue
 }
 if(mode==='refreshEmpty'){reply({...m,status:'cached',vehicle:{}});assert.equal(model.range,'682km');tap('解锁');assert.equal(frames.length,3);continue}
 if(mode==='refreshCache'){
  reply({...m,status:'cached',message:'刷新超时'});assert.ok(draw().lines.includes('上次车况'));tap('解锁');assert.equal(frames.length,3);continue
 }
 if(mode==='refreshBlocked'){
  reply({v:1,type:'reply',status:'blocked',message:'手机端未就绪'});assert.equal(model.range,'682km');assert.equal(model.line,'手机端未就绪');continue
 }
 reply({...m,status:mode==='refresh'?'ready':'refreshed',vehicle:{...m.vehicle,totalKm:688,updatedLabel:'10:48'}})
 assert.ok(draw().lines.includes('续航 688km'));assert.ok(draw().taps['10:48']);continue
}
if(cases.indexOf(mode)<19){model.onDestroy();continue}
if(mode==='resumed'){
 let lost=cb;model.onHide();model.onShow();lost({message:'invalid'});assert.equal(frames.at(-1).type,'hello');continue
}
if(mode==='longPress'){
 tap('解锁');assert.equal(frames.length,2)
 function hold(node){if(!node)return false;let fn=node.o?.onBubbleEvents?.longpress;if(fn){fn.call(model);return true}return node.kids?.some(hold)}
 assert.ok(hold(model.render()));assert.equal(frames.at(-1).type,'status');continue
}
if(mode==='stale')now+=46000
tap('解锁');assert.equal(frames.at(-1).type,'status')
if(mode==='change')m.controlDirections.lock='lock'
if(mode==='otherVehicle')m.vehicleId='other'
if(mode==='staleBlock')m.blocked={lock:'禁止'}
if(mode==='checkMode')m.mode='offline'
reply(m)
if(['change','otherVehicle','staleBlock','checkMode'].includes(mode)){assert.equal(frames.at(-1).type,'status');continue}
assert.equal(frames.at(-1).type,'prepare');assert.equal(frames.at(-1).controlDirection,'unlock')
let conf={...fx.prepareConfirmReply,id:frames.at(-1).id}
if(mode==='complete')conf={v:1,type:'reply',status:'confirm',token:conf.token,action:'lock',message:'确认解锁车辆？'}
if(mode==='confirmMode')conf.mode='demo'
if(mode==='badToken')conf.token='bad'
if(mode==='wrongAction')conf.action='climate'
reply(conf)
if(['badToken','wrongAction','confirmMode'].includes(mode)){assert.ok(!draw().taps['确认执行']);continue}
assert.ok(draw().taps['确认执行'])
tap('确认执行');assert.equal(frames.at(-1).type,'prepare')
now+=500
if(mode==='replay'){cb({message:JSON.stringify(fx.brandSwitchConfigPush)});model.ok();assert.equal(frames.at(-1).type,'status');assert.ok(!frames.some(x=>x.type==='execute'));continue}
if(mode==='cancel')tap('取消')
else if(mode==='expired')tick(12000)
else if(mode==='hidden')model.onHide()
if(['cancel','expired','hidden'].includes(mode)){assert.equal(frames.at(-1).type,'cancel');assert.ok(!frames.some(x=>x.type==='execute'));continue}
tap('确认执行');model.ok();cb({message:JSON.stringify(conf)})
assert.equal(frames.at(-1).type,'execute');assert.equal(frames.at(-1).token,conf.token)
if(mode==='timeoutExec'){tick(15000);assert.ok(model.line.includes('结果未知'))}
else {reply(fx.executeAckDispatched);assert.equal(model.line,'同步中…');reply(fx.executeAckDispatched)}
assert.equal(frames.filter(x=>x.type==='execute').length,1)
model.onDestroy()
}
console.log(cases.length,'scenarios passed')
