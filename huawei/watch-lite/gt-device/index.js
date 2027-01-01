(function(){
var pkg="com.otrong.carcontrol.phone",certs=["CC0C3A4BB1EF0745253D9CAFC6A0A141D692D8FB8DF8141BE89ADEE3CE05E8C8", "51219F2D15849D119BC53B1046CF7E5861FA806919504850D678EB5438DBD3D7"],api,seq=0,waiting="",batch=null,timer=null,active=false,cert=1,current=0,attempt=0;
function stop(){
 ++current;active=false;waiting="";batch=null;
 if(timer!==null){clearTimeout(timer);timer=null}
 if(api&&api.unsubscribeMsg)try{api.unsubscribeMsg()}catch(e){}
 api=null
}
function done(vm,msg){
 stop();mode="idle";state=null;choice=null;autoExec=false;token="";vm.line=msg;vm.scene=0
}
function arm(ms,fn){
 if(timer!==null)clearTimeout(timer);
 var token=current,serial=++clock;
 timer=setTimeout(function(){
  if(serial!==clock||token!==current||!active)return;
  timer=null;fn()
 },ms)
}
var clock=0;
function issue(vm,stage){
 if(mode!=="sync"){end(vm,"连接中断，点此重连");return}
 if(!attempt&&waiting.indexOf("status_")!==0&&stage!=="接口"){
  stop();attempt=1;cert=1-cert;active=true;
  arm(1100,function(){connect(vm)});
  return
 }
 done(vm,stage==="接口"?"穿戴服务不可用":"连接失败，点击重试")
}
function connect(vm){
 var ticket=++current,started=false,phase="初始化";

 function ok(){return active&&ticket===current}
 function fail(a,b){if(ok())issue(vm,phase,a,b)}
 function begin(){
  if(!ok()||started||phase!=="订阅")return;
  started=true;phase="握手";

  try{send(vm,true)}catch(e){if(ok())issue(vm,"握手调用",e)}
 }
 function subscribe(){
  if(!ok()||phase!=="指纹")return;
  phase="订阅";
  arm(2000,function(){if(!started){begin()}});
  try{
   api.subscribeMsg({success:function(r){
    if(!ok())return;
    if(!r||r.isRegister){begin();return}
    if(r.isFileType||r.type===1){receivedPhoto(vm,r.file||r.name||r.data);return}
    try{receive(vm,typeof r==="string"?r:typeof r.message==="string"?r.message:r.data)}catch(e){if(ok())end(vm,"消息异常，请查手机")}
   },fail:function(a,b){if(ok())issue(vm,"订阅出错",a,b)}})
  }catch(e){fail(e)}
 }
 function fingerprint(){
  if(!ok()||phase!=="包名")return;
  phase="指纹";
  arm(3500,function(){issue(vm,"指纹超时")});
  try{api.setFingerprint({appName:pkg,appCert:certs[cert],complete:subscribe,fail:fail})}catch(e){fail(e)}
 }
 function setup(){
  if(!ok()||phase!=="探测")return;
  phase="包名";
  arm(3500,function(){issue(vm,"包名超时")});
  try{api.setPackageName({appName:pkg,complete:fingerprint,fail:fail})}catch(e){fail(e)}
 }
 function detect(v){
  if(!ok()||phase!=="初始化")return;

  phase="探测";
  function next(x){
   if(!ok()||phase!=="探测")return;
   setup()
  }
  if(!api.detect){next("-");return}
  arm(1500,function(){next("T")});
  try{api.detect({bundleName:pkg,success:function(){next("OK")},fail:function(a,b){next()}})}catch(e){next("E")}
 }
 try{

  api=requireNative("system.wearengine");
  if(!api||!api.setPackageName||!api.setFingerprint||!api.subscribeMsg||!api.sendMsg){issue(vm,"接口");return}
  if(api.getWearEngineVersion){
   arm(800,detect);
   api.getWearEngineVersion({sdkVersion:"3",complete:detect,fail:function(){detect()}})
  }else detect()
 }catch(e){fail(e)}
}
function send(vm,hello){
 var id=(hello?"hello_":"status_")+(++seq)+"_"+String(Date.now()%1000000);
 var req={v:1,type:hello?"hello":"status",id:id};
 if(hello){req.minPhoneApp="0.1.14";req.bandApp="0.1.20";req.lite=true}
 waiting=id;
 arm(8000,function(){if(waiting===id)issue(vm)});
 function fail(){if(waiting===id)issue(vm)}
 api.sendMsg({deviceId:"remote",bundleName:pkg,abilityName:"",message:JSON.stringify(req),success:function(){},fail:fail})
}
function pdir(id,d){
 if(!d||id.indexOf("lynk_")===0||id==="trunk"||id==="unlock"||id==="find"||id==="window_toggle"||id==="climate_toggle")return false;
 return id==="lock"?d==="lock"||d==="unlock":d==="open"||d==="close"
}
function sendExec(vm,key){
 var q={action:choice.id,token:key,compactAck:true};
 if(state&&state.vehicleId)q.vehicleId=state.vehicleId;
 panel(vm,"execute");request(vm,"execute",q)
}
function receive(vm,raw){
 if(!active||typeof raw!=="string"||raw.length>4096)return;
 var m=JSON.parse(raw);
 if(!m)return;
 if(m._hwf===1){
  if(typeof m.m!=="string"||typeof m.d!=="string"||m.n<1||m.n>12||m.n%1!==0||m.i%1!==0||m.i<0||m.i>=m.n)return;
  if(!batch||batch.id!==m.m)batch={id:m.m,n:m.n,a:[],bytes:0,count:0};
  if(batch.n!==m.n||typeof batch.a[m.i]==="string")return;
  batch.bytes+=m.d.length;
  if(batch.bytes>4096){batch=null;return}
  batch.a[m.i]=m.d;
  if(++batch.count!==m.n)return;
  raw=batch.a.join("");batch=null;m=JSON.parse(raw)
 }
 if(!m||m.v!==1)return;
 if(m.type==="car_image_reply"){
  if(photoId&&m.id===photoId&&m.hash===wanted&&(m.total===0||m.fileTransfer===false))photoFailed(vm,"手机暂无车图");
  return
 }
 if(m.type==="config"||m.type==="config_push"){
  if(mode==="sync"||mode==="execute"||mode==="result"||mode==="switch_vehicle")return;
  if(mode==="confirm")cancel(vm,"配置已变更");
  if(state&&mode!=="recover"){clearWait();request(vm,"recover",{})}
  return
 }
 if(!waiting||m.id!==waiting)return;
 if(m.type==="hello-reply"&&waiting.indexOf("hello_")===0){
  try{send(vm,false)}catch(e){issue(vm,"车况调用",e)}return
 }
 if(mode==="execute"&&(m.type==="execute_ack"||m.type==="reply")){
  if(m.status==="dispatched"){
   pending=choice;tries=0;readBack(vm);return
  }
  finish(vm,m.status==="phone_confirm"?"请在手机确认":m.message||"请查看手机结果");return
 }
 if(m.type!=="reply")return;
 if(mode==="check"){
  var match=actionFor(m,choice.id);
  if(m.status!=="ready"||!m.vehicle||typeof m.vehicle!=="object"||!sameCar(m)||!match||match.reason||
   match.dir!==choice.dir||match.title!==choice.title||match.seen!==choice.seen){
   finish(vm,"状态变化，点此重读");return
  }
  clearWait();
  var q={brand:state.brand,action:choice.id};
  if(state.vehicleId)q.vehicleId=state.vehicleId;
  if(!has(state.tapActions,choice.id)&&pdir(choice.id,choice.dir))q.controlDirection=choice.dir;
  request(vm,"prepare",q);return
 }
 if(mode==="prepare"){
  if(m.status!=="confirm"||m.action!==choice.id||typeof m.token!=="string"||m.token.length!==36||
   (m.mode!==undefined&&m.mode!=="live")||m.vehicleGuard||m.vehicleCached||m.phoneConfirmation||
   (choice.id==="window_toggle"&&m.controlStates&&m.controlStates[choice.id]&&m.controlStates[choice.id]!==choice.seen)||
   (m.brand&&m.brand!==state.brand)||(m.vehicleId&&m.vehicleId!==state.vehicleId)||
   (m.controlDirections&&m.controlDirections[choice.id]&&m.controlDirections[choice.id]!==choice.dir)){
   finish(vm,m.status==="confirm"?"操作不匹配，请刷新":m.message||"手机未授权");return
  }
  clearWait();
  if(m.confirmationRequired===false||autoExec){
   autoExec=false;buzz();
   sendExec(vm,m.token);return
  }
  token=m.token;expires=Date.now()+12000;
  vm.line=short(m.message&&m.message!==choice.title?m.message:"请核对车辆和操作",16);panel(vm,"confirm");buzz();
  arm(12000,function(){cancel(vm,"确认超时，已取消")});return
 }
 if(mode==="sync"||mode==="refresh"||mode==="recover"||mode==="result"||mode==="poll"||mode==="switch_vehicle")loaded(vm,m)
}
var pending=null,tries=0,mode="idle",state=null,choice=null,autoExec=false,token="",expires=0,items=[],idx=0,page=0,reload=false;
var labels={lock:"车锁",unlock:"解锁",find:"寻车",trunk:"后备箱",climate:"空调",climate_toggle:"切换空调",window_toggle:"切换车窗",window_vent:"窗微开",window_open:"窗全开",heat:"升温",cool:"降温",purify:"净化",defrost:"除霜",engine:"发动机",sunroof:"天窗",charge_port:"充电口",sentry:"哨兵",li_remote:"授权驾驶",li_frunk:"前备厢",li_left:"左滑门",li_right:"右滑门",li_wheel:"方向盘加热",lynk_unlock:"功能1",lynk_window:"功能2",lynk_kjck:"功能3",lynk_ccqk:"功能4"};
var icons={unlock:"lock-open",window_toggle:"window_open",climate_toggle:"climate",engine:"lynk-engine",sunroof:"lynk-sunroof",charge_port:"lynk-charge-port",li_frunk:"trunk",li_left:"window_open",li_right:"window_open",li_wheel:"heat",li_remote:"lock-open"};
var glyphMap=[["空调","climate"],["微开|透气","window_vent"],["天窗|遮阳","lynk-sunroof"],["窗","window_open"],["备箱|备厢|座桶","trunk"],["寻车|闪灯|鸣笛","find"],["充电口","lynk-charge-port"],["升温","heat"],["降温","cool"],["净化","purify"],["除霜","defrost"],["哨兵","sentry"],["发动|启动|熄火|电驱","lynk-engine"],["锁","lock"]];
function hasAny(t,p){
 var a=p.split("|"),i=0;
 for(;i<a.length;i++)if(t.indexOf(a[i])>=0)return true;
 return false
}
function customLabel(m,id){
 if(id.indexOf("lynk_")===0&&(m.brand!=="LYNKCO"||(m.controlStates||{})[id]==="unknown"))return "";
 var r=m.controlLabels&&m.controlLabels[id],t=typeof r==="string"?r.trim():"";
 return !t||t.length>5||t==="待验证"||t.indexOf("槽位")===0||t.length===3&&t.slice(0,2)==="功能"&&"1234".indexOf(t.charAt(2))>=0?"":t
}
function unlockedCar(m){
 return !!m&&(m.lockState==="unlocked"||m.lockState!=="locked"&&hasAny(String(m.vehicle&&m.vehicle.motion||""),"车锁未关|未上锁|未锁车|未闭锁|车门未锁"))
}
function isDual(m){
 return !!m&&(has(m.mapped,"unlock")||has(m.available,"unlock")||typeof m.lockState==="string"&&!m.lockState&&!unlockedCar(m))
}
function glyphByLabel(t){
 if(t)for(var i=0;i<glyphMap.length;i++)if(hasAny(t,glyphMap[i][0]))return glyphMap[i][1];
 return ""
}
function iconFor(a){
 var dual=isDual(state);
 if(a.id==="unlock")return "lock-open";
 if(a.id==="lock")return !dual&&a.dir==="lock"&&unlockedCar(state)?"lock-open":"lock";
 if(a.custom==="上锁")return !dual&&a.dir==="lock"?"lock-open":"lock";
 var g=glyphByLabel(a.custom);
 if(g)return g;
 if(a.id.indexOf("lynk_")===0)return "settings";
 return icons[a.id]||a.id
}
function short(x,n){return String(x||"").slice(0,n)}
function has(a,id){return Array.isArray(a)&&a.indexOf(id)>=0}
function clearWait(){
 ++clock;if(timer!==null)clearTimeout(timer);timer=null;waiting="";batch=null
}
function buzz(){
 if(state&&state.haptics)try{requireNative("system.vibrator").vibrate({mode:"short"})}catch(e){}
}
function panel(vm,next){
 // Mount one immutable view per snapshot. Only the progress line changes while waiting.
 mode=next;vm.scene=vm.scene===1?2:1
}
function end(vm,msg){
 if(mode==="confirm"){cancel(vm,msg);return}
 if(state){finish(vm,msg,true);return}
 done(vm,msg)
}
function finish(vm,msg,drop){
 if(pending&&pending.id==="window_toggle")pending.seen="";
 pending=null;autoExec=false;clearWait();if(drop)reload=true;home(vm,short(msg,14))
}
function sameCar(m){
 return state&&m.brand===state.brand&&m.vehicleId===state.vehicleId&&m.vehicleName===state.vehicleName
}
// Wear Engine transfers the PNG as a file, independently of the request/reply channel.
// Keep binary data outside the JS heap. A reply only acknowledges queuing, not receipt.
var wanted="",photo="",photoId="",photoAt=0,photoNote="",photoFiles=[];
function imageName(h){return "pcc_car_"+h+".png"}
function safeHash(s){
 if(typeof s!=="string"||s.length<6||s.length>32)return false;
 for(var i=0;i<s.length;i++){
  if("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-".indexOf(s.charAt(i))<0)return false
 }
 return true
}
function photoState(){
 return photoId&&Date.now()-photoAt>15000?"车图接收超时":photoNote
}
function photoFailed(vm,note){
 photoId="";photoNote=note;
 if(vm.line==="已请求车图")vm.line=note;
 if(mode==="settings")panel(vm,"settings")
}
function receivedPhoto(vm,file){
 if(!wanted||!active||!state)return;
 if(file&&typeof file==="object")file=file.name||file.uri;
 if(typeof file!=="string")return;
 var name=imageName(wanted),uri="internal://app/"+name;
 if(file!==name&&file!==uri){
  if(file.indexOf("internal://app/")!==0||file.indexOf("..")>=0||file.slice(file.lastIndexOf("/")+1)!==name)return;
  uri=file
 }
 photoId="";photoNote="车图已接收";
 if(vm.line==="已请求车图")vm.line="已连接";
 if(photo===uri)return;
 photo=uri;
 if(!has(photoFiles,uri)){
  photoFiles.push(uri);
  if(photoFiles.length>4){
   var old=photoFiles.shift();
   try{requireNative("system.file")["delete"]({uri:old,success:function(){},fail:function(){}})}catch(e){}
  }
 }
 if(mode==="home"||mode==="settings")panel(vm,mode)
}
function syncPhoto(vm,m,force){
 var h=m.carImageHash,off=m.dial&&(m.dial.car==="off"||m.dial.car==="none");
 if(!safeHash(h)||m.noCarImage||m.vehicleGuard||off){
  wanted=photo=photoId="";photoNote=off?"手机已关闭车图":"手机未提供车图";return
 }
 if(wanted===h&&!force&&(photo||photoId&&Date.now()-photoAt<15000))return;
 wanted=h;photo="";photoAt=Date.now();photoNote="正在接收车图";
 var id="car_"+(++seq)+"_"+String(photoAt%1000000),ticket=current;
 photoId=id;
 function ok(){return active&&ticket===current&&photoId===id&&wanted===h}
 function fail(){if(ok())photoFailed(vm,"车图请求失败")}
 function fetch(){
  if(!ok())return;
  if(waiting||mode==="confirm"){fail();return}
  try{api.sendMsg({deviceId:"remote",bundleName:pkg,abilityName:"",message:JSON.stringify({
   v:1,type:"car_image",id:id,hash:h,index:0
  }),success:function(){},fail:fail})}catch(e){fail()}
 }
 if(!force)try{
  var file=requireNative("system.file"),uri="internal://app/"+imageName(h);
  if(file&&file.access){
   file.access({uri:uri,success:function(){if(ok())receivedPhoto(vm,uri)},fail:fetch});return
  }
 }catch(e){}
 fetch()
}
function carPicture(vm){
 var src=photo;
 function bad(){
  if(photo!==src)return;
  photo="";photoNote="车图加载失败";
  if(mode==="home")panel(vm,"home")
 }
 return _c("image",{attrs:{src:src},staticStyle:{width:page?328:286,height:page?136:96,objectFit:"contain"},onBubbleEvents:{error:bad}})
}
function guard(m){
 // Huawei omits the live mode field. An explicitly non-live reply stays read-only.
 if(typeof m.brand!=="string"||!m.brand||m.mode!==undefined&&m.mode!=="live"||m.brandControls===false)return "当前仅可查看";
 if(m.vehicleGuard)return "请在手机核对车辆";
 if(m.phoneConfirmation)return "请在手机确认";
 if(m.controlPending||m.lockedQueueId)return "请查看手机进度";
 if(m.status==="cached"||m.vehicleCached)return "缓存车况，请刷新";
 if(m.status!=="ready"&&m.status!=="refreshed")return "请刷新车况";
 return m.controlNotice||""
}
function actionFor(m,id){
 if(typeof id!=="string"||typeof labels[id]!=="string")return null;
 var dir=(m.controlDirections||{})[id]||"",custom=customLabel(m,id),title=custom||labels[id],s=(m.controlStates||{})[id];
 var isLynk=id.indexOf("lynk_")===0,dualLock=(has(m.mapped,"unlock")||has(m.available,"unlock"))&&(has(m.mapped,"lock")||has(m.available,"lock"));
 var why=guard(m)||(m.blocked||{})[id]||"";
 if(!why&&(!has(m.available,id)||m.mapped&&!has(m.mapped,id)))why="暂不可用";
 if(s==="loading")why="加载中";
 if(s==="unknown"||s==="state_unknown")why=isLynk?"待识别":"状态未知";
 var valid=true;
 if(id==="lock"){
  if(dir==="unlock"&&(dualLock||m.lockState!=="unlocked"))title=custom||"解锁";
  else if(dir==="lock"&&(dualLock||m.lockState!=="locked"))title=custom||"上锁";
  else if(!dir&&!m.lockState&&(has(m.tapActions,id)||has(m.available,id)))title=custom||"车锁";
  else valid=false
 }else if(id==="unlock"){
  valid=(!dir||dir==="unlock")&&(dualLock||m.lockState!=="unlocked");
  if(valid)title=custom||"解锁"
 }else if(isLynk){
  valid=!!custom&&(!dir||dir==="open"||dir==="close"||dir==="lock"||dir==="unlock")
 }else if(id==="trunk"){
  valid=!dir||dir==="open"||dir==="close";
  if(!custom){
   if(m.vehicleType==="two_wheel")title=dir==="close"?"关座桶":"开座桶";
   else if(dir)title=(dir==="open"?"开":"关")+title
  }
 }else if(id==="find"||id==="window_toggle"||id==="climate_toggle"){
  valid=!dir
 }else if(has(m.tapActions,id)){
  valid=!dir||dir==="open"||dir==="close"
 }else if(dir==="open"||dir==="close"){
  if(!custom){
   if(id==="window_open"||id==="window_vent"){if(dir==="close")title="关窗"}
   else title=(dir==="open"?"开":"关")+title
  }
 }else valid=false;
 var seen=valid&&!why&&(s==="on"||s==="off")?s:"";
 if(seen==="on"&&dir==="open"||seen==="off"&&dir==="close")why="请刷新车况";
 return {id:id,title:title,custom:custom,dir:dir,seen:seen,reason:why||(valid?"":"方向未知")}
}
// Read only, never replay a tap. An ACK does not establish the window position.
function readBack(vm){
 clearWait();home(vm,"同步中…");
 mode="result";
 arm(++tries===1?1300:2600,function(){request(vm,"result",{})})
}
function loaded(vm,m){
 var kind=mode;
 clearWait();
 if(!m.vehicle||typeof m.vehicle!=="object"||!m.brand||
   m.status!=="ready"&&m.status!=="refreshed"&&m.status!=="cached"){
  end(vm,short(m.message||"请检查手机端车况",14));return
 }
 if(kind==="switch_vehicle"&&m.vehicleId!==choice.id||(kind==="refresh"||kind==="result"||kind==="poll")&&!sameCar(m)){
  finish(vm,"车辆变化，点此重读");return
 }
 if(kind==="poll"&&!reload&&m.status==="ready"&&state.status==="ready"){
  // Skip an identical snapshot so a background read does not remount the dial.
  m.id=state.id;
  if(JSON.stringify(m)===JSON.stringify(state)){mode="home";schedule(vm);return}
 }
 var msg="";
 if(kind==="result"){
  var win=pending.id==="window_toggle",now=actionFor(m,pending.id);
  var changed=now&&!now.reason&&(win?now.seen&&now.seen!==pending.seen:now.dir!==pending.dir);
  var flip=win||!!pending.dir&&pending.id!=="unlock"&&pending.id!=="trunk"&&!has(m.tapActions,pending.id)&&(pending.id!=="lock"||m.lockState==="locked"||m.lockState==="unlocked");
  if(!changed&&tries<3&&(flip||now&&now.reason)){readBack(vm);return}
  if(win&&!changed){finish(vm,"");return}
  pending=null
 }
 var dual=!!(m.bandDisplay&&m.bandDisplay.twoPage);
 // A timed-out widget refresh may carry an empty reading. Do not erase known data
 // or re-enable actions from a previous snapshot.
 if(sameCar(m)&&(m.status==="cached"||m.vehicleCached)&&
  typeof m.vehicle.totalKm!=="number"&&typeof m.vehicle.electricKm!=="number"&&
  typeof m.vehicle.electricPercent!=="number"&&typeof m.vehicle.fuelKm!=="number"&&
  typeof m.vehicle.fuelPercent!=="number")m.vehicle=state.vehicle;
 if(!sameCar(m)||dual!==!!(state.bandDisplay&&state.bandDisplay.twoPage))page=dual?1:0;
 state=m;items=[];reload=false;
 var list=m.mapped||m.available,i,a,used={};
 if(Array.isArray(list)){
  for(i=0;i<list.length&&i<32&&items.length<5;i++){
   a=actionFor(m,list[i]);
   if(a&&!used[a.id]){items.push(a);used[a.id]=true}
  }
 }
 var v=m.vehicle,d=m.dial||{},two=m.vehicleType==="two_wheel",
  ek=typeof v.electricKm==="number"?v.electricKm:null,
  fk=!two&&typeof v.fuelKm==="number"?v.fuelKm:null,
  ep=typeof v.electricPercent==="number"?v.electricPercent:null,
  fp=!two&&typeof v.fuelPercent==="number"?v.fuelPercent:null,
  km=typeof v.totalKm==="number"?v.totalKm:ek!==null&&fk!==null?ek+fk:ek!==null?ek:fk;
 vm.name=short(m.vehicleName||m.brandName||"我的座驾",10);
 vm.range=(d.hero==="elec_pct"||km===null)&&ep!==null?ep+"%":km!==null?km+"km":fp!==null?fp+"%":"--";
 var mot=typeof v.motion==="string"?v.motion.trim():"";
 if(m.brand!=="GALAXY"&&m.brand!=="GEELY"&&has(["状态未知","未知","--","—"],mot))mot="";
 if(d.meta==="min"&&mot&&!hasAny(mot,"未关|未锁|开启|异常|故障|报警")&&(!hasAny(mot,"充电|快充|慢充|补能")||hasAny(mot,"未充电|未插枪|已充满|充电完成|充电结束|补能完成")))mot="";
 vm.detail=m.lockState==="unlocked"?"未锁车":short(mot,5)||(d.meta!=="min"&&m.lockState==="locked"?"已锁车":"");
 syncPhoto(vm,m,false);
 if(m.status==="cached"&&short(m.message,5)==="卡片已回传")msg="车况时间未变";
 home(vm,msg)
}
// One timer serves the visible dial, a pending action or a transport deadline.
function schedule(vm){
 arm(12000,function(){if(mode==="home"&&!waiting)request(vm,"poll",{})})
}
function interactive(){
 // A tap takes priority over an in-flight background read. Its late reply is ignored.
 if(mode==="poll"){clearWait();mode="home"}
 return mode==="home"
}
function home(vm,msg){
 var base=state.status==="cached"||state.vehicleCached?"上次车况":"已连接";
 choice=null;autoExec=false;token="";vm.line=msg||base;
 panel(vm,"home");
 if(!pending){
  if(msg)arm(2800,function(){if(mode==="home"){vm.line=base;schedule(vm)}});
  else schedule(vm)
 }
}
function request(vm,kind,fields){
 if(!active||waiting)return;
 var id=kind+"_"+(++seq)+"_"+String(Date.now()%1000000);
 fields.v=1;fields.type=kind==="check"||kind==="recover"||kind==="result"||kind==="poll"?"status":kind;fields.id=id;waiting=id;mode=kind;
 if(kind!=="result"&&kind!=="poll")vm.line=kind==="execute"?"正在发送指令":kind==="refresh"?"正在刷新…":kind==="recover"?"重读车况…":kind==="switch_vehicle"?"正在切换…":"核对操作…";
 function fail(){
  if(waiting!==id)return;
  // At most one read-only recovery. Never replay a refresh or a control.
  if(kind==="poll"){clearWait();mode="home";schedule(vm);return}
  if(kind==="refresh"){clearWait();request(vm,"recover",{});return}
  if(kind==="result"){finish(vm,"未收到回复",true);return}
  finish(vm,kind==="execute"?"结果未知，请核对车辆":"未收到回复，点此重连",true)
 }
 arm(kind==="refresh"?11000:kind==="recover"||kind==="check"||kind==="result"||kind==="poll"?5000:15000,fail);
 try{api.sendMsg({deviceId:"remote",bundleName:pkg,abilityName:"",message:JSON.stringify(fields),success:function(){},fail:fail})}catch(e){fail()}
}
function cancel(vm,msg){
 if(mode!=="confirm")return;
 var key=token;token="";autoExec=false;clearWait();mode="cancel";
 try{api.sendMsg({deviceId:"remote",bundleName:pkg,abilityName:"",message:JSON.stringify({v:1,type:"cancel",token:key,id:"cancel_"+(++seq)+"_"+Date.now()}),success:function(){},fail:function(){}})}catch(e){}
 if(active)home(vm,msg==="操作已取消"?"":msg)
}
function sync(vm){
 if(waiting||mode==="confirm"||mode==="sync"||mode==="result")return;
 stop();choice=pending=null;autoExec=false;token="";photoId="";active=true;
 vm.line="正在连接…";
 if(state)panel(vm,"sync");else mode="sync";
 attempt=0;connect(vm)
}
function refresh(vm){
 if(mode==="refresh"||mode==="recover"){finish(vm,"已停止等待，点此重读",true);return}
 if(!interactive())return;
 if(reload){sync(vm);return}
 request(vm,"refresh",{})
}
function control(vm,i,longPress){
 if(!interactive()||waiting||!items[i])return;
 var a=items[i];
 if(reload){sync(vm);return}
 if(a.reason){home(vm,short(a.reason,8));return}
 if(state.trigger==="long_press"&&!longPress){home(vm,"请长按车控按钮");return}
 choice=a;autoExec=!!longPress&&state.trigger==="long_press";request(vm,"check",{})
}
function confirm(vm){
 if(mode!=="confirm"||!token)return;
 var t=Date.now();
 if(t>=expires){cancel(vm,"确认已超时");return}
 if(t<expires-11550)return;
 var key=token;token="";clearWait();
 sendExec(vm,key)
}
function garage(vm){
 if(!state.vehicles||state.vehicles.length<2||!interactive())return;
 idx=0;panel(vm,"cars")
}
function car(vm,d){
 if(mode!=="cars"||waiting)return;
 var list=state.vehicles;
 if(d){idx=(idx+list.length+d)%list.length;panel(vm,"cars");return}
 choice=list[idx];
 if(!choice.id||choice.id===state.vehicleId){home(vm);return}
 request(vm,"switch_vehicle",{vehicleId:choice.id})
}
function hide(vm){
 if(mode==="confirm")cancel(vm,"已取消");
 stop();choice=pending=null;autoExec=false;token="";photoId="";mode="idle";vm.line="正在连接…";
 if(state)panel(vm,"idle");else vm.scene=0
}
// ACE Lite, 454 px round display. Match the full Vela round dial with an optional car photo.
var ink=0xeaf3fa,muted=0xa9bed1,surface=0x172639,blue=0x1862e8,green=0x53e3bb;
function props(st,tap){
 var o={staticStyle:st};
 if(tap)o.onBubbleEvents={click:tap};
 return o
}
function text(t,w,h,size,color,tap){
 var o=props({width:w,height:h,fontSize:size,color:color||ink,textAlign:"center"},tap);
 o.attrs={value:t};return _c("text",o)
}
function image(id,n){
 return _c("image",{attrs:{src:"common/images/"+id+".png"},staticStyle:{width:n,height:n}})
}
function box(w,h,children,row,bg,r,tap,hold){
 var st={width:w,height:h,flexDirection:row?"row":"column",justifyContent:"center",alignItems:"center"};
 if(bg){st.backgroundColor=bg;st.borderRadius=r||0}
 var o=props(st,tap);
 if(hold)o.onBubbleEvents.longpress=hold;
 return _c("div",o,children)
}
function button(t,w,fn,primary){
 return box(w,52,[text(t,w,44,22)],true,primary?blue:surface,26,fn)
}
function energy(v,k,d){
 var km=k==="electric"&&typeof d.evKm==="number"?d.evKm:v[k+"Km"],p=v[k+"Percent"];
 var val=typeof km==="number"?km+"km":"",pct=typeof p==="number"&&p>=0&&p<=100;
 if(pct)val+=(val?" / ":"")+p+"%";
 if(!val)return null;
 var a=[box(172,30,[image("energy-"+k,21),text(val,147,30,val.length>11?18:20)],true)];
 if(pct&&d.bars!==false){
  var bar=[],width=Math.round(132*p/100);
  if(width)bar.push(box(width,5,[],true,k==="electric"?green:0xffbd59,2));
  if(width<132)bar.push(box(132-width,5,[],true,0x3a4653,2));
  a.push(box(132,5,bar,true))
 }
 return box(172,36,a)
}
// Keep the action name stable. A confirmed active state changes the fill only.
function tile(vm,i,w,h,scale){
 var a=items[i],dual=isDual(state);
 var on=a!==pending&&(a.seen==="on"||a.dir==="close"||(a.id==="lock"?!dual&&unlockedCar(state):a.id.indexOf("lynk_")===0&&a.dir==="lock"));
 var ic=iconFor(a);
 var n=page?h>120?76:h>106?60:w<120?40:51:25;
 var label=page?w<120?17:h>106?22:19:18;
 var caption=state.brand==="DEEPAL"&&a.id==="climate"&&!a.custom?"空调":a.title;
 var kids=[image(ic,n),text(caption,w,page?30:25,label+scale,a.reason?muted:ink)];
 return box(w,h,kids,false,a.reason?0x162235:on?blue:surface,19,function(){if(items[i]===a)control(vm,i)},
  state.trigger==="long_press"?function(){if(items[i]===a)control(vm,i,true)}:null)
}
function grid(vm,scale){
 // Vela round: 1, 2 and 3 occupy one row. 4 is 2+2, 5 is 3+2.
 var n=items.length,cols=n===3||n===5?3:2,h=page?n===1?138:n===2?116:102:photo?60:65;
 var rows=[],start=0,gap=page?11:7;
 if(!n)return box(316,124,[text(short(guard(state)||"手机未配置车控",14),310,42,20,muted),button("重新连接",165,vm.sync)]);
 while(start<n){
  var count=Math.min(n-start,cols),w=page?n===1?210:n===2?159:cols===3?104:157:n===4?136:count===3?94:start?119:141;
  var row=[],j;
  for(j=0;j<count;j++){
   if(j)row.push(box(gap,1,[]));
   row.push(tile(vm,start+j,w,h,scale))
  }
  rows.push(box(344,h+gap,row,true));start+=count
 }
 return box(350,page?284:photo?132:142,rows)
}
function background(t,content){
 if(!t||!has(["sky","ridge","city","coast","alpine"],t.themeId)){
  return page===2?box(454,454,[content],false,0x0a101b):content
 }
 var day=t.variant==="day";
 if(t.mode==="schedule"&&typeof t.dayStartMinute==="number"&&typeof t.nightStartMinute==="number"){
  var now=new Date(),from=t.dayStartMinute;
  day=(now.getHours()*60+now.getMinutes()-from+1440)%1440<(t.nightStartMinute-from+1440)%1440
 }
 var size={width:454,height:454};
 var src="common/themes/square/"+t.themeId+(day?"-day":"-night")+".jpg";
 return _c("stack",{staticStyle:size},[
  _c("image",{staticStyle:{width:454,height:454,objectFit:"fill"},attrs:{src:src}}),
  _c("div",{staticStyle:size,dynamicStyle:{backgroundColor:function(){return day?"#880d1626":"#550d1626"}}},[]),
  content
 ])
}
function dashboard(vm){
 var d=state.dial||{},v=state.vehicle,s=d.scale==="L"?2:d.scale==="S"?-2:0;
 var a=[],readings=[],multi=state.vehicles&&state.vehicles.length>1;
 var stamp=short(v.updatedLabel||"等待车况",10);
 function line(){return short(vm.line,8)}
 function normal(){return vm.line==="已连接"||vm.line==="上次车况"}
 var brief=normal()&&stamp.length<=5;
 function clock(){return normal()?stamp:brief?short(vm.line,4):line()}
 function settings(){
  return box(page?152:104,page?48:40,[image("settings",22),text("设置",58,34,19)],true,surface,24,vm.settings)
 }
 if(page!==2){
  if(page)a.push(box(252,34,[box(9,9,[],true,green,4),text(function(){return normal()?vm.line:short(vm.line,4)},normal()?92:188,32,21)],true,0,0,vm.refresh));
  if(d.title!==false)a.push(text(short(vm.name,multi?7:9)+(multi?" ﹀":""),282,page?42:32,page?26:photo?21:23,ink,vm.garage));
  if(photo&&!page)a.push(carPicture(vm));
  var e=energy(v,"electric",d),f=state.vehicleType==="two_wheel"?null:energy(v,"fuel",d),stats=[];
  if(page){
   var r=vm.range,u=r.indexOf("km")>0?"km":r.indexOf("%")>0?"%":"",val=r.slice(0,r.length-u.length);
   var size=(val.length>4?48:photo?62:74)+s;
   a.push(box(368,photo?74:98,[box(50,1,[]),text(val,Math.min(258,Math.round(size*0.6*val.length)+8),size+10,size),
    box(50,size,[box(1,size-37,[]),text(u,50,35,23)])],true))
  }else stats.push(text("续航 "+vm.range,vm.detail?photo?195:226:320,photo?34:55,(photo?26:vm.range.length>5?28:32)+s));
  if(vm.detail){
   stats.push(box(9,9,[],true,state.lockState==="unlocked"?0xffbe60:green,4));
   stats.push(text(vm.detail,vm.detail.length>3?112:82,34,page?21:18))
  }
  if(!page)a.push(box(350,photo?36:57,stats,true));
  if(e)readings.push(e);if(f)readings.push(f);
  if(readings.length)a.push(box(350,page?54:photo?36:44,readings,true));
  if(page){
   if(photo)a.push(carPicture(vm));
   a.push(box(300,38,stats,true));
   a.push(box(112,46,[image("chevron-down",27)],true,0,0,vm.flip))
  }
 }
 if(page!==1){
  var row=[box(page?194:185,page?44:34,[image("refresh",20),text(page?clock:stamp,brief?82:158,34,stamp.length>8?16:19)],true,page?0:0x192636,18,vm.refresh)];
  if(!page)row.push(text(line,134,34,16,muted,vm.refresh));
  a.push(box(360,page?80:photo?40:48,row,true));
  a.push(grid(vm,s));
  if(d.settings!==false||page)a.push(box(200,page?90:46,d.settings===false?[]:[settings()]))
 }
 // The theme stack anchors each layer at the origin. Only the pager has side gutters.
 var content=box(page?378:454,454,a);
 if(page){
  var dots=[];
  for(var i=1;i<3;i++){
   var n=i===page?10:7;
   dots.push(box(34,28,[box(n,n,[],true,i===page?0x9ee9ce:0x738293,5)],true))
  }
  content=box(454,454,[box(38,1,[]),content,box(38,86,dots,false,0,0,vm.flip)],true)
 }
 return background(state.theme,content)
}
function screen(vm){
 if(mode==="settings"){
  return box(454,454,[text("穿戴设置",254,42,26),text("腕上车控  0.1.20",282,36,20,muted),
   text(photoState(),312,37,19,green),box(246,60,[button("重新读取车图",224,vm.picture)]),
   box(246,62,[button(page?"本次切为单屏":"本次切为双页",224,vm.toggle)]),
   box(246,62,[button("重新连接",224,vm.sync)]),box(246,62,[button("返回",164,vm.back,true)])])
 }
 if(mode==="cars"||mode==="switch_vehicle"){
  var carInfo=state.vehicles[idx];
  return box(454,454,[text("我的车库  "+(idx+1)+"/"+state.vehicles.length,260,48,22,muted),
   text(short(carInfo.name,11),352,66,30),text(function(){return mode==="switch_vehicle"?vm.line:short(carInfo.metric,14)},330,43,20,green),
   box(320,65,[button("上一辆",132,vm.prev),box(10,1,[]),button("下一辆",132,vm.next)],true),
   box(320,65,[button("返回",112,vm.back),box(10,1,[]),button(carInfo.id===state.vehicleId?"当前车辆":"切换车辆",149,vm.select,true)],true)])
 }
 if(mode==="confirm"){
  return box(454,454,[text(vm.name,284,46,23,muted),image(iconFor(choice),48),
   text(choice.title,310,60,34),text(function(){return vm.line},371,50,21),
   text("12 秒内确认，超时取消",291,40,19,muted),
   box(324,74,[button("取消",133,vm.back),box(12,1,[]),button("确认执行",151,vm.ok,true)],true)])
 }
 return dashboard(vm)
}
function startup(vm){
 return box(454,454,[text("腕上车控",280,54,24),text("续航 --",305,70,36),
  box(300,60,[image("refresh",22),text(function(){return vm.line},230,44,22,muted)],true,0x192636,30,vm.sync)])
}
return new ViewModel({
 data:{name:"腕上车控",range:"--",detail:"",line:"正在连接…",scene:0},
 styleSheet:{classSelectors:{root:{width:454,height:454,backgroundColor:0x000000,flexDirection:"column",justifyContent:"center",alignItems:"center"}}},
 render:function(){
  var vm=this;
  function draw(){return screen(vm)}
  return _c("div",{staticClass:["root"],onBubbleEvents:{swipe:vm.swipe}},[
   _i(function(){return vm.scene===0},function(){return startup(vm)}),
   _i(function(){return vm.scene===1},draw),_i(function(){return vm.scene===2},draw)
  ])
 },
 onInit:function(){},
 onShow:function(){if(mode==="idle")sync(this)},
 onHide:function(){hide(this)},onDestroy:function(){hide(this)},
 back:function(){if(mode==="confirm")cancel(this,"操作已取消");else if(mode==="settings"||mode==="cars")home(this)},
 prev:function(){car(this,-1)},next:function(){car(this,1)},select:function(){car(this,0)},
 garage:function(){garage(this)},sync:function(){sync(this)},refresh:function(){refresh(this)},
 ok:function(){confirm(this)},
 settings:function(){if(interactive())panel(this,"settings")},
 picture:function(){
  if(mode!=="settings")return;
  if(!wanted){sync(this);return}
  if(!photoId||Date.now()-photoAt>15000)syncPhoto(this,state,true);
  home(this,photoId?"已请求车图":photoState())
 },
 swipe:function(e){if(e&&(page===1&&e.direction==="up"||page===2&&e.direction==="down"))this.flip()},
 flip:function(){if(page&&interactive()){page=page===1?2:1;home(this)}},
 toggle:function(){if(mode==="settings"){page=page?0:1;home(this)}}
})
})();
