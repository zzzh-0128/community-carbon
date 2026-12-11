<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { beijingDate, type createResidentClient } from '../../api/client';
import type { Row } from '../../api/types';
const props=defineProps<{api:ReturnType<typeof createResidentClient>;accounts:Row[]}>();
const report=ref<Row|null>(null), error=ref(''), busy=ref(false), membership=ref('');
const to=ref(beijingDate()), from=ref(beijingDate(new Date(Date.now()-29*86400000)));
async function load() {
  busy.value=true;error.value='';
  try {report.value=await props.api.get(`/me/reports?from=${from.value}&to=${to.value}${membership.value?'&membershipId='+membership.value:''}`)}
  catch(e){error.value=(e as Error).message}finally{busy.value=false}
}
function choose(event:any){membership.value=event.detail.value==='0'?'':String(props.accounts[Number(event.detail.value)-1]?.membershipId||'');void load()}
onMounted(load);
</script>
<template>
  <view class="card">
    <text class="title">我的低碳统计</text>
    <text class="muted">仅统计本人记录，可分别查看各段历史社区账户。</text>
    <picker :range="['全部本人账户',...accounts.map(a=>a.communityName+' #'+a.membershipId)]" @change="choose">
      <view class="form-input">{{ membership ? '账户 #'+membership : '全部本人账户' }} · 点击切换</view>
    </picker>
    <text class="label">开始日期</text>
    <picker mode="date" :value="from" @change="from=$event.detail.value"><view class="form-input">{{ from }}</view></picker>
    <text class="label">结束日期</text>
    <picker mode="date" :value="to" @change="to=$event.detail.value"><view class="form-input">{{ to }}</view></picker>
    <button class="ui-button primary" :disabled="busy" @click="load">{{ busy?'查询中…':'查询统计' }}</button>
    <text v-if="error" class="notice error">{{ error }}</text>
  </view>
  <view v-if="report" class="card">
    <text class="title">期间实际奖励 {{ report.awardedPoints }} 分</text>
    <text>减排 {{ report.carbonKg }} kgCO₂e · 参与活动 {{ report.activityCount }} 场</text>
    <text>已完成兑换 {{ report.completedOrders }} 笔 · 已取消 {{ report.cancelledOrders }} 笔 · 已驳回 {{ report.rejectedOrders }} 笔</text>
    <text class="muted">奖励按行为发生日计入，仅计实际奖励流水；兑换按北京时间下单日归集，状态以查询时为准。</text>
    <text class="title spaced">行为发生日趋势</text>
    <view v-for="day in report.trend" :key="day.date" class="trend-row">
      <text>{{ day.date }}</text><text>{{ day.awardedPoints }} 分 · {{ day.carbonKg }} kg</text>
    </view>
  </view>
</template>
<style scoped>.trend-row{display:flex;justify-content:space-between;padding:10px 0;border-bottom:1px solid #e5eee8;font-size:13px}</style>
