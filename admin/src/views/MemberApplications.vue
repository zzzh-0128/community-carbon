<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, statusNames, statusTypes } from '../api.js'

const props = defineProps({ community: { type: Number, required: true }, roles: Boolean })
const base = '/admin/communities/' + props.community
const rows = ref([])
const loading = ref(false)
const busy = ref(false)
const selected = ref(null)
const approve = ref(true)
const reason = ref('')
const decisionError = ref('')

async function refresh() {
  loading.value = true
  try { rows.value = await api.get(base + (props.roles ? '/members' : '/member-applications')) }
  finally { loading.value = false }
}
function open(row) {
  decisionError.value = ''
  selected.value = row
  approve.value = true
  reason.value = ''
}
async function decide() {
  if (busy.value || !selected.value) return
  busy.value = true
  try {
    await api.post(base + '/member-applications/' + selected.value.id + '/decision', {
      approved: approve.value, reason: approve.value ? '' : reason.value.trim()
    })
    selected.value = null
    ElMessage.success('审核结果已保存')
    await refresh()
  } catch (error) { decisionError.value = selected.value?.applicationType === 'TRANSFER' && error.response?.status === 409 ? '暂未通过：归属状态变化或原社区仍有待审申报、待审核或待领取订单。请居民结清后刷新再审。' : '审核未完成，请刷新列表后重试。' } finally { busy.value = false }
}
async function setRole(row) {
  if (busy.value || row.owner) return
  const grant = !row.administrator
  try {
    await ElMessageBox.confirm(
      grant ? '授予该居民本社区的管理权限？' : '移除该居民在本社区的管理权限？',
      row.displayName, { confirmButtonText: '确认', cancelButtonText: '取消' }
    )
  } catch { return }
  busy.value = true
  try {
    const path = base + '/administrators/' + row.id
    if (grant) await api.put(path)
    else await api.delete(path)
    ElMessage.success('管理员角色已更新')
    await refresh()
  } catch {} finally { busy.value = false }
}
onMounted(() => refresh().catch(() => {}))
</script>

<template>
  <section class="panel">
    <div class="panel-head"><h2>{{ roles ? '社区成员与角色' : '加入与转入申请' }}</h2><el-button @click="refresh().catch(()=>{})" :disabled="loading">刷新列表</el-button></div>
    <el-table v-loading="loading" :data="rows" row-key="id" :empty-text="roles ? '暂无成员' : '暂无加入或转入申请'">
      <el-table-column prop="displayName" label="居民姓名" min-width="135" />
      <template v-if="roles">
        <el-table-column prop="username" label="登录账号" min-width="140" />
        <el-table-column label="本社区角色" width="125"><template #default="{row}">{{ row.owner ? '负责人' : row.administrator ? '管理员' : '居民' }}</template></el-table-column>
        <el-table-column label="操作" min-width="135"><template #default="{row}"><el-button v-if="!row.owner" type="primary" link :disabled="busy" @click="setRole(row)">{{ row.administrator ? '移除管理权限' : '设为管理员' }}</el-button></template></el-table-column>
      </template>
      <template v-else>
        <el-table-column label="申请类型" width="100"><template #default="{row}">{{ row.applicationType === 'TRANSFER' ? '转入' : '首次加入' }}</template></el-table-column>
        <el-table-column prop="sourceCommunityName" label="原社区" min-width="120" />
        <el-table-column label="状态" width="95"><template #default="{row}"><el-tag :type="statusTypes[row.status]">{{ statusNames[row.status] }}</el-tag></template></el-table-column>
        <el-table-column prop="reason" label="驳回原因" min-width="130" />
        <el-table-column label="操作" width="85"><template #default="{row}"><el-button v-if="row.status==='PENDING'" type="primary" link @click="open(row)">审核</el-button></template></el-table-column>
      </template>
    </el-table>
  </section>
  <el-dialog :model-value="!!selected" :title="selected?.applicationType === 'TRANSFER' ? '审核居民转入申请' : '审核居民加入申请'" width="460px" @close="selected=null">
    <form v-if="selected" class="review" @submit.prevent="decide">
      <strong>{{ selected.displayName }}</strong>
      <p v-if="selected.applicationType === 'TRANSFER'">从 {{ selected.sourceCommunityName }} 转入。通过前会再次检查原社区未完事项；通过后关闭旧归属、取消未结束报名并建立零余额新账，原社区历史账户保留只读。</p>
      <el-alert v-if="decisionError" :title="decisionError" type="warning" :closable="false" />
      <el-radio-group v-model="approve" aria-label="审核结果"><el-radio :value="true">通过</el-radio><el-radio :value="false">驳回</el-radio></el-radio-group>
      <label v-if="!approve">驳回原因<el-input v-model.trim="reason" required maxlength="500" type="textarea" /></label>
      <el-button type="primary" native-type="submit" :loading="busy" :disabled="!approve && !reason">确认审核</el-button>
    </form>
  </el-dialog>
</template>


