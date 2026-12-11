export function availableViews(role, communities) {
  if (role === 'PLATFORM_ADMIN') return [{ id: 'platform', title: '社区入驻审核' }]
  const views = [{ id: 'onboarding', title: '我的入驻申请' }]
  if (communities.length) views.unshift(
    { id: 'dashboard', title: '社区统计与导出' },
    { id: 'announcements', title: '社区公告' },
    { id: 'logs', title: '操作日志' },
    { id: 'members', title: '居民加入审核' },
    { id: 'roles', title: '管理员维护' },
    { id: 'activities', title: '活动管理' },
    { id: 'rules', title: '积分规则' },
    { id: 'claims', title: '减排申报审核' },
    { id: 'adjustments', title: '积分账本与调分' },
    { id: 'rewards', title: '奖品管理' },
    { id: 'orders', title: '兑换订单' }
  )
  return views
}
