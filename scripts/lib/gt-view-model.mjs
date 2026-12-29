// ACE Lite consumes the completion value of the script. Terser treats a
// top-level IIFE as a statement and can turn its result into boolean true.
// Apply this AFTER all compression, including the ES5 compatibility pass.
export function finishGtViewModel(code, label) {
  const ctor = /\bnew ViewModel\(([\w$]+)\)/g
  const matches = [...code.matchAll(ctor)]
  if (matches.length !== 1 || code.includes('__gtModel')) {
    throw new Error('Unexpected Lite ViewModel constructor in ' + label)
  }
  const step = {
    'pages/index/index.js': 1,
    'pages/session/session.js': 2,
    'pages/loader/loader.js': 3
  }[label]
  const arg = matches[0][1]
  const boot = step ? arg + '.render=function(){return _c("div",{staticClass:["boot"]},[_c("text",{staticClass:["status"],attrs:{value:function(){return "腕上车控  '+step+'/3"}}})])},' +
    arg + '.styleSheet.classSelectors.status={width:454,height:454,fontSize:26,color:16777215,textAlign:"center"},' : ''
  const body = code.replace(ctor, () => '(' + boot + '__gtModel=new ViewModel(' + arg + '))')
  // The Lite runtime sets global.$app. Some hosts also expose getApp().
  return '(function(getApp){var __gtModel;\n' + body +
    '\nreturn __gtModel;})(typeof getApp==="function"?getApp:function(){return typeof $app==="undefined"?null:$app;});'
}
