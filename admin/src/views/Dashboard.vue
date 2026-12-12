<script setup>
import { ref, onMounted, onUnmounted, nextTick } from 'vue'
import * as echarts from 'echarts'
import { api } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const report = ref(null), chartEl = ref(null), busy = ref(false)
const applied = ref(null)
const today = new Date(Date.now()+28800000).toISOString().slice(0,10)
const from = ref(new Date(Date.now()+28800000-29*86400000).toISOString().slice(0,10)), to = ref(today)
let chart
const base = '/admin/communities/'+props.community
const query = range => '?from='+range.from+'&to='+range.to
async function load() {
  if (busy.value) return
  const range = { from: from.value, to: to.value }
  busy.value = true
  try {
    const result = await api.get(base+'/reports'+query(range))
    report.value = result
    applied.value = range
    await nextTick()
    chart ||= echarts.init(chartEl.value)
    chart.setOption({tooltip:{trigger:'axis'},legend:{data:['实际奖励积分','参与人数']},grid:{left:55,right:55,bottom:50},xAxis:{type:'category',data:report.value.trend.map(x=>x.date)},yAxis:[{type:'value',name:'积分'},{type:'value',name:'人数',minInterval:1}],series:[{name:'实际奖励积分',type:'line',data:report.value.trend.map(x=>x.awardedPoints)},{name:'参与人数',type:'bar',yAxisIndex:1,data:report.value.trend.map(x=>x.participants)}]})
  } catch {} finally { busy.value=false }
}
async function download(kind) {
  if (!applied.value) return
  const range = { ...applied.value }
  try {
    const blob=await api.get(base+'/exports/'+kind+query(range),{responseType:'blob'})
    const url=URL.createObjectURL(blob), a=document.createElement('a')
    a.href=url;a.download=kind+'-'+range.from+'-'+range.to+'.csv';a.click();URL.revokeObjectURL(url)
  } catch {}
}
const resize=()=>chart?.resize()
onMounted(()=>{load();window.addEventListener('resize',resize)})
onUnmounted(()=>{window.removeEventListener('resize',resize);chart?.dispose()})
</script>
<template>
  <section class="panel">
    <form class="report-filter" @submit.prevent="load">
      <label>开始日期 <input v-model="from" type="date" required /></label>
      <label>结束日期 <input v-model="to" type="date" required /></label>
      <el-button native-type="submit" type="primary" :loading="busy">查询统计</el-button>
      <el-button :disabled="!applied || busy" @click="download('ledger')">导出积分流水 CSV</el-button>
      <el-button :disabled="!applied || busy" @click="download('orders')">导出订单 CSV</el-button>
    </form>
    <template v-if="report">
      <p class="applied-scope">已应用统计及导出范围：{{ applied.from }} 至 {{ applied.to }}（北京时间）</p>
      <div class="metrics">
        <article><small>当前成员</small><strong>{{ report.memberCount }}</strong></article>
        <article><small>期间开始活动</small><strong>{{ report.activityCount }}</strong></article>
        <article><small>实际奖励积分</small><strong>{{ report.awardedPoints }}</strong></article>
        <article><small>减排 kgCO₂e</small><strong>{{ report.carbonKg }}</strong></article>
        <article><small>参与人数</small><strong>{{ report.participantCount }}</strong></article>
        <article><small>完成兑换</small><strong>{{ report.completedOrders }}</strong></article>
        <article><small>取消 / 驳回</small><strong>{{ report.cancelledOrders }} / {{ report.rejectedOrders }}</strong></article>
      </div>
      <p class="muted">成员数统计时点：{{ report.memberCountAt }}（北京时间）；奖励与参与趋势按行为发生日归集，奖励仅计实际 CLAIM 入账；订单按北京时间创建日筛选并区分当前状态。</p>
    </template>
    <div ref="chartEl" role="img" aria-label="按行为发生日统计的实际奖励积分与参与人数趋势" style="height:360px;width:100%"></div>
  </section>
</template>
<style scoped>
.report-filter{display:flex;gap:12px;align-items:center;flex-wrap:wrap;margin-bottom:24px}.report-filter input{padding:8px;border:1px solid #ccd8d3;border-radius:6px}.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(125px,1fr));gap:15px}.metrics article{padding:16px;background:#f2f8f5;border-radius:10px}.metrics strong{display:block;font-size:27px;margin-top:8px}.muted{font-size:13px;color:#64756c;line-height:1.8}
</style>
