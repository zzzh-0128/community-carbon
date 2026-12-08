export function availableViews(role, communities) {
  if (role === 'PLATFORM_ADMIN') return [{ id: 'platform', title: '社区入驻审核' }]
  const views = [{ id: 'onboarding', title: '我的入驻申请' }]
  if (communities.length) views.unshift(
    { id: 'members', title: '居民加入审核' },
    { id: 'roles', title: '管理员维护' }
  )
  return views
}
