export function vehicleMotionTone(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (/未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/.test(value)) return 'warning'
  if ((!/未充电|未插枪|已充满|充电完成|充电结束|补能完成/.test(value) || /正在充电|充电中|快充中|慢充中|超充中|充电剩余/.test(value)) && /正在充电|充电中|^充电$|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(value)) return 'charging'
  if (/已驻车|^驻车$|已停车|^停车$|停止行驶|停驶/.test(value)) return 'parked'
  if (/行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$/.test(value)) return 'driving'
  return 'unknown'
}

export function vehicleMotionDot(motion, day) {
  const tone = vehicleMotionTone(motion)
  if (tone === 'warning') return day ? '#9f4a13' : '#ffb16a'
  if (tone === 'charging') return day ? '#683bbc' : '#c7a7ff'
  if (tone === 'parked') return day ? '#17648f' : '#53b9f5'
  if (tone === 'driving') return day ? '#176e63' : '#55d8c8'
  return day ? '#667787' : '#8999a6'
}
