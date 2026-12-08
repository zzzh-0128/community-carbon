import axios from 'axios'
import { ElMessage } from 'element-plus'

export const api = axios.create({ baseURL: '/api', timeout: 15000 })
export const sessionKey = 'carbon-admin-session'
api.interceptors.request.use(config => {
  const token = sessionStorage.getItem(sessionKey)
  if (token) config.headers.Authorization = 'Bearer ' + token
  return config
})
api.interceptors.response.use(response => response.data, error => {
  const status = error.response?.status
  if (status === 401 && error.config?.url !== '/sessions') {
    sessionStorage.removeItem(sessionKey)
    window.dispatchEvent(new Event('session-ended'))
  }
  const messages = {400:'请检查必填信息及长度。',401:'请检查账号密码，或重新登录。',403:'当前账号无权执行此操作。',404:'记录已不存在，请刷新列表。',409:'记录状态已变更、名称重复或已有待审申请，请刷新后再试。'}
  ElMessage.error(messages[status] || '请求未完成，请检查网络后重试。')
  return Promise.reject(error)
})

export const statusNames = {PENDING:'待审核', APPROVED:'已通过', REJECTED:'已驳回', WITHDRAWN:'已撤回'}
export const statusTypes = {PENDING:'warning', APPROVED:'success', REJECTED:'danger', WITHDRAWN:'info'}
