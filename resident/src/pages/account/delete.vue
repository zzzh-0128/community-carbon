<script setup lang="ts">
import { ref, computed } from "vue";
import type { createResidentClient } from "../../api/client";
const props=defineProps<{api:ReturnType<typeof createResidentClient>}>();
const password=ref("");const confirmation=ref("");const preview=ref<any>(null);const successors=ref<Record<string,number>>({});const busy=ref(false);const error=ref("");
const blocked=computed(()=>preview.value?.ownedCommunities.some((c:any)=>!c.successors.length));
async function inspect(){
 if(busy.value)return;busy.value=true;error.value="";
 try{preview.value=await props.api.request('/me/deletion/preview','POST',{password:password.value});successors.value={};confirmation.value="";}catch(e){error.value=(e as Error).message;}finally{busy.value=false;}
}
async function closeAccount(){
 if(busy.value)return;
 const accepted=await new Promise<boolean>(resolve=>uni.showModal({title:"永久注销账号",content:"未领取订单将取消并退回积分及库存，所有剩余积分随后放弃。个人资料与凭证将删除，注销无法撤销。确定继续？",confirmText:"确认注销",success:r=>resolve(!!r.confirm),fail:()=>resolve(false)}));
 if(!accepted)return;busy.value=true;error.value="";
 try{await props.api.request('/me/deletion','POST',{password:password.value,confirmation:confirmation.value,successors:successors.value});password.value="";await props.api.logout();}catch(e){error.value=(e as Error).message;}finally{busy.value=false;}
}
function select(c:any,event:any){const candidate=c.successors[Number(event.detail.value)];if(candidate)successors.value[String(c.id)]=candidate.id;}
</script>
<template>
 <view class="card">
  <text class="title">注销账号</text>
  <text class="note">注销无法撤销。账号的个人资料、申报凭证和登录权限会被清除。社区仍保留使用随机账号标记的账务和业务记录，以供历史对账；这些记录不等同于完全匿名数据。本地版尚未确定正式发布后的留存期限。</text>
  <text class="label">验证当前密码</text><input class="form-input" v-model="password" password maxlength="72" placeholder="输入当前密码" @input="preview=null" />
  <button class="ui-button ghost" :disabled="busy || !password" @click="inspect">{{ preview ? '刷新注销预览' : '验证并查看注销事项' }}</button>
 </view>
 <template v-if="preview">
  <view class="card"><text class="title">各期社区积分账户</text>
   <text v-if="!preview.accounts.length">暂无积分账户</text>
   <view v-for="a in preview.accounts" :key="a.membershipId" class="history"><text>{{ a.communityName }} · 账户 #{{ a.membershipId }}</text><text>{{ a.endedAt ? '历史账户' : '当前账户' }} · 剩余 {{ a.balance }} 积分</text></view>
   <text class="reason">所有账户的剩余积分（包括订单退回积分）都会放弃，并保留相应流水。</text>
  </view>
  <view class="card"><text class="title">待处理事项</text>
   <text>待审核申报 {{ preview.pendingClaims }} 项、社区申请 {{ preview.pendingApplications }} 项，将撤回。</text><text>有效报名 {{ preview.activeEnrollments }} 项，将取消。</text>
   <text>未领取订单 {{ preview.openOrders.length }} 项，将取消并退回积分和库存；已领取订单保留完成状态。</text>
   <view class="history" v-for="o in preview.openOrders" :key="o.id"><text>订单 #{{ o.id }} · {{ o.rewardName }} · {{ o.points }} 积分</text><text>{{ o.status === 'READY' ? '待领取' : '待审核' }}</text></view>
  </view>
  <view class="card" v-for="c in preview.ownedCommunities" :key="c.id">
   <text class="title">移交 {{ c.name }} 负责人</text>
   <template v-if="c.successors.length"><text class="note">请选择一位现有管理员接任，再确认注销。</text>
    <picker :range="c.successors" range-key="displayName" @change="select(c,$event)"><view class="form-input">{{ c.successors.find((u:any)=>u.id===successors[String(c.id)])?.displayName || '点击选择接任管理员' }}</view></picker>
   </template>
   <text v-else class="reason">当前没有可接任的管理员。请用此账号登录本地管理后台，在该社区的“管理员维护”页，将另一位当前居民设为管理员，然后返回此页刷新预览。</text>
  </view>
  <view class="card"><text class="label">输入“注销账号”确认放弃所有剩余积分</text><input class="form-input" v-model="confirmation" placeholder="注销账号" />
   <text class="note">预览后如事项发生变化，最终操作会按确认时的最新状态处理；交接人资格变化时请刷新重试。</text>
   <button class="ui-button primary" :disabled="busy || blocked || confirmation!=='注销账号' || preview.ownedCommunities.some((c:any)=>!successors[String(c.id)])" @click="closeAccount">永久注销账号</button>
  </view>
 </template>
 <view v-if="error" class="feedback error" role="alert">{{ error }}</view>
</template>

