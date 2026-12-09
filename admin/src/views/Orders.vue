<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const path = '/admin/communities/' + props.community + '/orders'
const rows = ref([]), detail = ref(null), dialog = ref(false), busy = ref(false)
const names = {PENDING:'待审核',READY:'待领取',COMPLETED:'已领取',REJECTED:'已驳回',CANCELLED:'已取消'}
async function load() { rows.value = await api.get(path) }
async function show(row) { try { detail.value = await api.get(path+'/'+row.id); dialog.value = true } catch {} }
async function action(row,kind) {
  if (busy.value) return
  let body
  try {
    if (kind==='reject' || kind==='cancel') {
      const result = await ElMessageBox.prompt('将退回本订单扣除的积分和一件库存，请填写原因。',kind==='reject'?'驳回订单':'取消订单',{inputValidator:value=>!!value?.trim() && value.trim().length<=500 || '请填写 1 至 500 字原因',confirmButtonText:'确认退回',cancelButtonText:'返回'})
      body = kind==='reject' ? {approved:false,reason:result.value.trim()} : {reason:result.value.trim()}
    } else {
      await ElMessageBox.confirm(kind==='issue'?'请现场核对居民及订单，确认实物已经发放。':'审核通过后订单进入待领取。',kind==='issue'?'确认发放':'通过审核',{confirmButtonText:'确认',cancelButtonText:'返回'})
      if (kind==='approve') body = {approved:true}
    }
    busy.value = true
    const endpoint = ['approve','reject'].includes(kind) ? 'decision' : kind
    const result = await api.post(path+'/'+row.id+'/'+endpoint,body)
    if (detail.value?.id===row.id) detail.value = result
    ElMessage.success('订单已更新'); await load()
  } catch {} finally { busy.value = false }
}
onMounted(() => load().catch(()=>{}))
</script>
<template>
  <section class="panel"><div class="panel-head"><h2>社区兑换订单</h2><el-button @click="load().catch(()=>{})">刷新</el-button></div>
    <el-table :data="rows" empty-text="暂无兑换订单">
      <el-table-column prop="id" label="订单号" width="90" /><el-table-column prop="displayName" label="居民" min-width="110" />
      <el-table-column prop="rewardName" label="奖品" min-width="120" /><el-table-column prop="points" label="扣除积分" width="100" />
      <el-table-column label="状态" width="95"><template #default="{row}">{{ names[row.status] }}</template></el-table-column>
      <el-table-column label="操作" min-width="260"><template #default="{row}">
        <el-button link @click="show(row)">详情</el-button>
        <template v-if="row.status==='PENDING'"><el-button link type="primary" :disabled="busy" @click="action(row,'approve')">通过</el-button><el-button link type="danger" :disabled="busy" @click="action(row,'reject')">驳回</el-button></template>
        <el-button v-if="row.status==='READY'" link type="primary" :disabled="busy" @click="action(row,'issue')">确认发放</el-button>
        <el-button v-if="['PENDING','READY'].includes(row.status)" link type="danger" :disabled="busy" @click="action(row,'cancel')">取消并退回</el-button>
      </template></el-table-column>
    </el-table>
  </section>
  <el-dialog v-model="dialog" title="订单详情与操作记录" width="680">
    <template v-if="detail"><p>订单 #{{ detail.id }} · {{ names[detail.status] }} · {{ detail.displayName }}（{{ detail.username }}）</p>
      <p>{{ detail.rewardName }} · {{ detail.points }} 积分 · 1 件</p><p>兑换时领取说明：{{ detail.instructions }}</p>
      <el-table :data="detail.history"><el-table-column prop="createdAt" label="时间" min-width="155" /><el-table-column label="状态" min-width="100"><template #default="{row}">{{ names[row.toStatus] }}</template></el-table-column><el-table-column prop="operatorName" label="操作人" /><el-table-column prop="reason" label="原因" min-width="130" /></el-table>
    </template>
  </el-dialog>
</template>
