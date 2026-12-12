<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const accounts = ref([]), entries = ref([]), dialog = ref(false), busy = ref(false)
const form = reactive({ membershipId: null, delta: '', reason: '' })
const requestId = ref('')
const sourceTitles = { CLAIM: '活动奖励', MANUAL: '人工调整', REDEMPTION: '奖品兑换', REDEMPTION_REFUND: '兑换退回', ACCOUNT_ABANDONMENT: '注销余额放弃' }
const sourceTitle = row => (sourceTitles[row.sourceType] || row.sourceType) + (row.sourceId == null ? '' : ' #' + row.sourceId)
const active = computed(() => accounts.value.filter(row => row.active))
const chosen = computed(() => accounts.value.find(row => row.membershipId === form.membershipId))
async function load() {
  [accounts.value, entries.value] = await Promise.all([
    api.get('/admin/communities/' + props.community + '/point-accounts'),
    api.get('/admin/communities/' + props.community + '/ledger')
  ])
}
function open() {
  Object.assign(form, { membershipId: null, delta: '', reason: '' })
  requestId.value = crypto.randomUUID()
  dialog.value = true
}
async function save() {
  if (busy.value) return
  const delta = Number(form.delta)
  if (!form.membershipId || !Number.isSafeInteger(delta) || delta === 0 || !form.reason.trim()) return ElMessage.warning('请选择居民，填写非零整数和调分理由')
  busy.value = true
  try {
    await api.post('/admin/point-adjustments', { communityId: props.community, membershipId: form.membershipId, delta, reason: form.reason, requestId: requestId.value })
    dialog.value = false
    ElMessage.success('调分已入账')
    await load()
  } catch {} finally { busy.value = false }
}
onMounted(() => load().catch(() => {}))
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>社区居民账本</h2><el-button type="primary" @click="open">人工调分</el-button></div>
    <el-table :data="accounts" empty-text="暂无居民账本">
      <el-table-column prop="displayName" label="居民" /><el-table-column prop="username" label="账号" />
      <el-table-column prop="membershipId" label="账本编号" /><el-table-column prop="balance" label="余额（分）" />
      <el-table-column label="状态"><template #default="{row}">{{ row.active ? '当前账本' : '历史账本（只读）' }}</template></el-table-column>
    </el-table>
  </section>
  <section class="panel" style="margin-top:24px">
    <div class="panel-head"><h2>积分流水</h2><el-button @click="load().catch(()=>{})">刷新</el-button></div>
    <el-table :data="entries" empty-text="暂无积分流水">
      <el-table-column prop="id" label="流水号" width="90" /><el-table-column prop="membershipId" label="账本" width="80" />
      <el-table-column label="业务来源" min-width="120"><template #default="{row}">{{ sourceTitle(row) }}</template></el-table-column>
      <el-table-column prop="delta" label="收支（分）" width="100" /><el-table-column prop="balanceAfter" label="入账后余额" width="110" />
      <el-table-column prop="carbonKg" label="减排 kgCO₂e" width="130" /><el-table-column prop="theoreticalPoints" label="理论积分" width="100" />
      <el-table-column prop="reason" label="入账理由" min-width="180" /><el-table-column prop="basis" label="系数依据" min-width="150" />
      <el-table-column prop="operatorId" label="操作人" width="90" /><el-table-column prop="createdAt" label="时间" min-width="170" />
    </el-table>
  </section>
  <el-dialog v-model="dialog" title="人工调整积分" width="500" :close-on-click-modal="!busy" :show-close="!busy">
    <form class="form-grid" @submit.prevent="save">
      <label>当前社区居民<el-select v-model="form.membershipId" required placeholder="选择当前账本"><el-option v-for="row in active" :key="row.membershipId" :value="row.membershipId" :label="row.displayName+'（'+row.username+'）余额 '+row.balance" /></el-select></label>
      <p v-if="chosen">当前余额 {{ chosen.balance }} 分，扣减后余额须大于或等于零。</p>
      <label>调整积分（正数增加，负数扣减）<el-input v-model="form.delta" type="number" step="1" required /></label>
      <label>调分理由<el-input v-model="form.reason" type="textarea" required maxlength="500" /></label>
      <el-button type="primary" native-type="submit" :loading="busy">确认入账</el-button>
    </form>
  </el-dialog>
</template>
