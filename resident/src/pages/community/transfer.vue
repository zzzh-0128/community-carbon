<script setup lang="ts">
import { computed, ref } from "vue";
import type { Membership, Row } from "../../api/types";
import type { createResidentClient } from "../../api/client";
const props = defineProps<{
  api: ReturnType<typeof createResidentClient>;
  membership: Membership;
  directory: Row[];
  reload: () => Promise<void>;
}>();
const emit = defineEmits<{ history: [] }>();
const preview = ref<Row | null>(null);
const busy = ref(false);
const error = ref("");
const message = ref("");
const targets = computed(() => props.directory.filter(c => c.id !== props.membership.communityId));
const names: Record<string,string> = {PENDING:"等待目标社区审核",APPROVED:"已通过",REJECTED:"已驳回",WITHDRAWN:"已撤回"};
async function run(work: () => Promise<void>) {
  if (busy.value) return;
  busy.value=true;error.value="";message.value="";
  try { await work(); } catch(e) { error.value=(e as Error).message; }
  finally { busy.value=false; }
}
function inspect(id: number) {
  return run(async () => { preview.value=null; preview.value=await props.api.get(`/communities/${id}/transfer-applications/preview`); });
}
function confirm(content: string): Promise<boolean> {
  return new Promise(resolve => uni.showModal({title:"确认转社区",content,confirmText:"确认申请",success:r=>resolve(!!r.confirm),fail:()=>resolve(false)}));
}
async function apply() {
  if (!preview.value?.canApply || busy.value) return;
  const target=preview.value.targetCommunityId;
  if(!await confirm(`申请转入${preview.value.targetCommunityName}？原社区${preview.value.balance}积分会保留在只读历史账本，新社区从零开始。通过前原归属持续有效。`)) return;
  await run(async () => {
    await props.api.request(`/communities/${target}/transfer-applications`,"POST");
    preview.value=null;message.value="转入申请已提交。审批通过前可继续使用原社区，新增待审申报或未完订单会阻止通过。";
    await props.reload();
  });
}
</script>
<template>
  <view v-if="membership.communityId" class="card">
    <text class="title">转入其他社区</text>
    <text>通过后原社区兑换权限结束，未结束的报名取消，旧余额与流水保留可查，新账从零开始。</text>
    <text>原社区的普通委派管理权限会收回；社区负责人保留独立的管理身份。</text>
    <text v-if="membership.pending">已有待审{{ membership.pending.applicationType === 'TRANSFER' ? '转入' : '加入' }}申请，请等待审批或先撤回。</text>
    <button v-for="c in targets" :key="c.id" class="ui-button" :disabled="busy" @click="inspect(c.id)">查看转入 {{ c.name }} 的影响</button>
    <view v-if="!targets.length" class="empty">暂无其他社区可转入</view>
  </view>
  <view v-if="preview" class="card">
    <text class="title">{{ preview.communityName }} → {{ preview.targetCommunityName }}</text>
    <text>原社区可用余额：{{ preview.balance }} 积分（不转移）</text>
    <text>待审申报：{{ preview.pendingClaims }}；待审核或待领取订单：{{ preview.openOrders }}</text>
    <text v-if="!preview.canApply" class="note">暂不能申请。请先结清未完事项并处理已有待审申请，再重新查看影响。</text>
    <text>提交后仍属于原社区；目标管理员通过前会再次核验未完事项。驳回或撤回均保留原归属。</text>
    <button class="ui-button primary" :disabled="busy || !preview.canApply" @click="apply">确认转入申请</button>
    <button class="ui-button ghost" :disabled="busy" @click="inspect(preview.targetCommunityId)">重新检查未完事项</button>
  </view>
  <text v-if="error" class="note">{{ error }}</text>
  <text v-if="message" class="note">{{ message }}</text>
  <view class="card">
    <text class="title">归属申请记录</text>
    <text v-if="!membership.applications?.length">暂无申请记录</text>
    <view v-for="a in membership.applications" :key="a.id" class="transfer-record">
      <text>{{ a.applicationType === 'TRANSFER' ? '转入' : '加入' }} {{ a.communityName }} · {{ names[a.status] || a.status }}</text>
      <text v-if="a.reason">原因：{{ a.reason }}</text>
    </view>
    <button class="ui-button" @click="emit('history')">查看当前与历史积分账本</button>
  </view>
</template>
<style scoped>
.transfer-record { display:flex; flex-direction:column; gap:6px; padding:10px 0; border-bottom:1px solid #e6ebe3; }
</style>

