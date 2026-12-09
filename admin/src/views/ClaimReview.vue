<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api, statusNames } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const rows = ref([]), selected = ref(null), reason = ref(''), busy = ref(false), proof = ref('')
let proofRequest = 0
async function load() { rows.value = await api.get('/admin/communities/' + props.community + '/claims') }
function clearProof() {
  if (proof.value) URL.revokeObjectURL(proof.value)
  proof.value = ''
}
async function open(row) {
  selected.value = row
  reason.value = ''
  clearProof()
  const request = ++proofRequest
  if (!row.proofId) return
  try {
    const blob = await api.get('/proofs/' + row.proofId, { responseType: 'blob' })
    if (request === proofRequest) proof.value = URL.createObjectURL(blob)
  } catch {}
}
async function decide(approved) {
  if (busy.value) return
  if (!approved && !reason.value.trim()) return ElMessage.warning('请填写驳回理由')
  busy.value = true
  try {
    const result = await api.post('/admin/claims/' + selected.value.id + '/decision', { approved, reason: reason.value || null })
    ElMessage.success(approved ? '审核通过，实际入账 ' + result.awardedPoints + ' 分' : '已驳回，可由居民修改重提')
    await load()
    selected.value = rows.value.find(row => row.id === selected.value.id)
  } catch {} finally { busy.value = false }
}
onMounted(() => load().catch(() => {}))
onUnmounted(() => { ++proofRequest; clearProof() })
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>减排申报</h2><el-button @click="load().catch(()=>{})">刷新</el-button></div>
    <el-table :data="rows" empty-text="暂无申报" @row-click="open">
      <el-table-column prop="displayName" label="居民" min-width="100" />
      <el-table-column prop="activityTitle" label="活动" min-width="140" />
      <el-table-column prop="behaviorDate" label="行为日期" width="120" />
      <el-table-column label="数量" width="110"><template #default="{row}">{{ row.quantity }} {{ row.unit }}</template></el-table-column>
      <el-table-column label="状态" width="95"><template #default="{row}">{{ statusNames[row.status] }}</template></el-table-column>
      <el-table-column prop="awardedPoints" label="实发积分" width="100" />
      <el-table-column label="操作" width="100"><template #default="{row}"><el-button link type="primary" @click.stop="open(row)">查看审核</el-button></template></el-table-column>
    </el-table>
  </section>
  <el-dialog :model-value="!!selected" title="申报依据与计算明细" width="680" @close="selected=null; ++proofRequest; clearProof()">
    <template v-if="selected">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="原始申报">{{ selected.displayName }} · {{ selected.activityTitle }} · {{ selected.behaviorDate }} · {{ selected.quantity }} {{ selected.unit }}</el-descriptions-item>
        <el-descriptions-item label="规则快照">{{ selected.category }} · 规则 #{{ selected.ruleVersionId }}，每{{ selected.unit }}减排 {{ selected.coefficient }} kgCO₂e</el-descriptions-item>
        <el-descriptions-item label="系数依据">{{ selected.basis }}</el-descriptions-item>
        <el-descriptions-item label="计算方式">减排量 = {{ selected.quantity }} × {{ selected.coefficient }} kgCO₂e；理论积分 = 向下取整（{{ selected.basePoints }} + 减排量 × {{ selected.pointsPerKg }}）</el-descriptions-item>
        <el-descriptions-item v-if="selected.status==='PENDING'" label="预计结果">减排 {{ selected.estimatedCarbonKg }} kgCO₂e；理论 {{ selected.estimatedPoints }} 分，实际发放还需按日/月剩余额度截取。</el-descriptions-item>
        <el-descriptions-item label="额度">按行为发生日期（北京时间）归集；日上限 {{ selected.dailyLimit }} 分，月上限 {{ selected.monthlyLimit }} 分。实际到账以审核事务中的剩余额度为准。</el-descriptions-item>
        <el-descriptions-item v-if="selected.status==='APPROVED'" label="审核结果">减排 {{ selected.carbonKg }} kgCO₂e；理论 {{ selected.theoreticalPoints }} 分，实发 {{ selected.awardedPoints }} 分。{{ selected.reason }}</el-descriptions-item>
        <el-descriptions-item v-else-if="selected.reason" label="处理理由">{{ selected.reason }}</el-descriptions-item>
      </el-descriptions>
      <p>申报凭证</p><img v-if="proof" :src="proof" alt="居民提交的行为凭证" style="max-width:100%;max-height:320px" /><p v-else>暂无可显示凭证</p>
      <form v-if="selected.status==='PENDING'" class="form-grid" @submit.prevent="decide(true)">
        <label>审核理由（驳回必填）<el-input v-model="reason" type="textarea" maxlength="450" placeholder="说明审核意见或驳回原因" /></label>
        <div><el-button type="primary" native-type="submit" :loading="busy">通过并入账</el-button><el-button type="danger" :disabled="busy" @click="decide(false)">驳回</el-button></div>
      </form>
    </template>
  </el-dialog>
</template>
