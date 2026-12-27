const LYNK_ICONS = {
  '车锁': 'lock', '上锁': 'lock-open', '解锁': 'lock',
  '空调': 'climate', '开空调': 'climate', '关空调': 'climate',
  '车窗': 'window_open', '窗全开': 'window_open', '窗微开': 'window_vent', '关窗': 'window_open',
  '后备箱': 'trunk', '寻车': 'find', '快升温': 'heat', '快降温': 'cool',
  '发动机': 'lynk-engine', '天窗': 'lynk-sunroof', '遮阳帘': 'lynk-sunroof',
  '净化': 'purify', '除霜': 'defrost', '哨兵': 'sentry', '充电口': 'lynk-charge-port'
}

export function actionIcon(action, direction, lynkLabel, dedicatedUnlock = false) {
  if (action === 'window_toggle') return '/common/images/window_open.png'
  if (action === 'lock') return dedicatedUnlock || direction !== 'lock' ? '/common/images/lock.png' : '/common/images/lock-open.png'
  if (action === 'unlock') return '/common/images/lock-open.png'
  if (action === 'climate_toggle') return '/common/images/climate.png'
  if (action === 'engine') return '/common/images/lynk-engine.png'
  if (action === 'charge_port') return '/common/images/lynk-charge-port.png'
  if (action === 'sunroof') return '/common/images/lynk-sunroof.png'
  if (action.indexOf('lynk_') === 0) {
    const glyph = Object.prototype.hasOwnProperty.call(LYNK_ICONS, lynkLabel) ? LYNK_ICONS[lynkLabel] : 'settings'
    return '/common/images/' + glyph + '.png'
  }
  if (action.indexOf('li_') === 0) {
    if (action === 'li_left' && typeof lynkLabel === 'string' && /闪灯|双闪|鸣笛|喇叭|寻车|位置/.test(lynkLabel)) {
      return '/common/images/find.png'
    }
    const glyph = { li_remote: 'lynk-engine', li_frunk: 'trunk', li_wheel: 'heat' }[action] || 'window_open'
    return '/common/images/' + glyph + '.png'
  }
  return '/common/images/' + action + '.png'
}
