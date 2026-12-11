<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api, sessionKey } from './api.js'
import { availableViews } from './navigation.js'
import CommunityApplications from './views/CommunityApplications.vue'
import MemberApplications from './views/MemberApplications.vue'
import Activities from './views/Activities.vue'
import Rules from './views/Rules.vue'
import ClaimReview from './views/ClaimReview.vue'
import PointAdjustments from './views/PointAdjustments.vue'
import Rewards from './views/Rewards.vue'
import Orders from './views/Orders.vue'
import Dashboard from './views/Dashboard.vue'
import Announcements from './views/Announcements.vue'
import OperationLogs from './views/OperationLogs.vue'

const me = ref(null), communities = ref([]), community = ref(null), view = ref('')
const registering = ref(false), busy = ref(false)
const credentials = reactive({username:'', password:''})
const views = computed(() => availableViews(me.value?.role, communities.value))
const selected = computed(() => views.value.find(item => item.id === view.value))
function reset() {
  me.value = null
  communities.value = []
  community.value = null
  credentials.password = ''
}
async function refresh() {
  const [profile, managed] = await Promise.all([api.get('/me'),api.get('/me/admin-communities')])
  me.value = profile
  communities.value = managed
  if (!managed.some(item => item.id === community.value)) community.value = managed[0]?.id ?? null
  if (!selected.value) view.value = views.value[0].id
}
async function login() {
  if (busy.value) return
  busy.value = true
  try {
    if (registering.value) {
      await api.post('/accounts', credentials)
      registering.value = false
      ElMessage.success('账号已创建')
    }
    const session = await api.post('/sessions',credentials)
    sessionStorage.setItem(sessionKey,session.token)
    credentials.password = ''
    await refresh()
  } catch {} finally { busy.value = false }
}
async function logout() {
  try {
    await api.delete('/sessions/current')
    sessionStorage.removeItem(sessionKey)
    reset()
  } catch {}
}
onMounted(async () => {
  window.addEventListener('session-ended',reset)
  if (sessionStorage.getItem(sessionKey)) {
    busy.value = true
    try { await refresh() } catch {} finally { busy.value = false }
  }
})
onUnmounted(() => window.removeEventListener('session-ended',reset))
</script>
<template>
  <div v-if="!me" class="entry">
    <section class="identity"><span class="leaf" aria-hidden="true"></span><strong>社区碳普惠</strong><h1>社区运营工作台</h1><p>社区入驻 · 居民审核 · 角色管理</p></section>
    <form class="login" @submit.prevent="login">
      <h2>{{ registering ? '注册负责人账号' : '登录工作台' }}</h2>
      <label>账号<el-input v-model="credentials.username" autocomplete="username" required minlength="3" maxlength="64" placeholder="请输入账号" /></label>
      <label>密码<el-input v-model="credentials.password" type="password" show-password :autocomplete="registering ? 'new-password' : 'current-password'" required :minlength="registering ? 8 : 1" maxlength="72" :placeholder="registering ? '至少 8 个字符' : '请输入密码'" /></label>
      <el-button type="primary" native-type="submit" :loading="busy">{{ registering ? '注册并登录' : '登录' }}</el-button>
      <el-button text @click="registering = !registering">{{ registering ? '返回登录' : '社区负责人注册' }}</el-button>
    </form>
  </div>
  <div v-else class="shell"><aside>
    <div class="brand"><span class="leaf"></span>社区碳普惠</div>
    <small>运营工作台</small>
    <nav aria-label="工作台导航"><button v-for="item in views" :key="item.id" :class="{active:view===item.id}" @click="view=item.id">{{ item.title }}</button></nav>
    <footer><strong>{{ me.displayName }}</strong><button @click="logout">退出登录</button></footer>
  </aside>
  <main><header><span>运营工作台 / {{ selected?.title }}</span><button class="text-link" @click="refresh().catch(()=>{})">刷新权限</button></header>
    <section class="heading"><h1>{{ selected?.title }}</h1>
    <el-select v-if="community && !['platform','onboarding'].includes(view)" v-model="community" aria-label="管理社区" style="width:210px"><el-option v-for="item in communities" :key="item.id" :value="item.id" :label="item.name" /></el-select></section>
    <CommunityApplications v-if="view==='platform' || view==='onboarding'" :key="view" :platform="view==='platform'" />
    <MemberApplications v-else-if="community && ['members','roles'].includes(view)" :key="view+'-'+community" :community="community" :roles="view==='roles'" />
    <Activities v-else-if="view==='activities' && community" :key="community" :community="community" />
    <Rules v-else-if="view==='rules' && community" :key="community" :community="community" />
    <ClaimReview v-else-if="view==='claims' && community" :key="community" :community="community" />
    <PointAdjustments v-else-if="view==='adjustments' && community" :key="community" :community="community" />
    <Rewards v-else-if="view==='rewards' && community" :key="community" :community="community" />
    <Dashboard v-else-if="view==='dashboard' && community" :key="community" :community="community" />
    <Announcements v-else-if="view==='announcements' && community" :key="community" :community="community" />
    <OperationLogs v-else-if="view==='logs' && community" :key="community" :community="community" />
    <Orders v-else-if="view==='orders' && community" :key="community" :community="community" />
  </main></div>
</template>
