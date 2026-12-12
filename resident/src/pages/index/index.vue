<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import DeletePanel from "../account/delete.vue";
import TransferPanel from "../community/transfer.vue";
import OverviewPanel from "../overview/index.vue";
import {
  beijingDate,
  createResidentClient,
  membershipMessage,
  type UniAdapter,
} from "../../api/client";
import type { Row, Profile, Membership, Ledger } from "../../api/types";
const api = createResidentClient(
  uni as unknown as UniAdapter,
  import.meta.env.VITE_API_BASE_URL || "/api",
);
const logged = ref(!!api.token());
const busy = ref(false);
const error = ref("");
const success = ref("");
const tab = ref("首页");
const mode = ref("登录");
const username = ref("");
const password = ref("");
const displayName = ref("");
const profile = ref<Profile | null>(null);
const member = ref<Membership>({
  communityId: null,
  pending: null,
});
const directory = ref<Row[]>([]);
const activities = ref<Row[]>([]);
const claims = ref<Row[]>([]);
const rewards = ref<Row[]>([]);
const orders = ref<Row[]>([]);
const pendingRedemptions = ref(api.pendingRedemptions());
const notices = ref<Row[]>([]);
const announcements = ref<Row[]>([]);
const ledger = ref<Ledger>({
  accounts: [],
  entries: [],
  carbonKg: 0,
});
const detail = ref<Row | null>(null);
const detailType = ref("");
const quantity = ref("");
const date = ref(beijingDate());
const photo = ref("");
const images = ref<Record<string, string>>({});
const tabs = ["首页", "活动", "兑换", "我的"];
const detailTitles: Record<string, string> = {
  activity: "活动详情",
  reward: "奖品详情",
  order: "订单详情",
  claims: "我的申报",
  ledger: "积分账本",
  orders: "兑换订单",
  community: "我的社区",
  notices: "社区公告",
  overview: "个人统计",
  profile: "个人资料",
  delete: "注销账号",
};
const pageTitle = computed(() =>
  detail.value ? detailTitles[detailType.value] : tab.value,
);
const sourceTitles: Record<string, string> = {
  CLAIM: "活动奖励",
  REDEMPTION: "奖品兑换",
  REDEMPTION_REFUND: "兑换退回",
  MANUAL: "人工调整",
  ACCOUNT_ABANDONMENT: "注销余额放弃",
};
const sourceTitle = (source: string) => sourceTitles[source] || source;
const communityName = computed(
  () =>
    directory.value.find((c) => c.id === member.value.communityId)?.name ||
    "尚未加入社区",
);
const gate = computed(() => membershipMessage(member.value));
const statuses: Record<string, string> = {
  PENDING: "等待审核",
  APPROVED: "已通过",
  REJECTED: "已驳回",
  WITHDRAWN: "已撤回",
  CANCELLED: "已取消",
  READY: "待领取",
  COMPLETED: "已领取",
  PUBLISHED: "进行中",
  ENROLLED: "已报名",
  ACTIVE: "已报名",
};
const status = (s: string) => statuses[s] || s;
const time = (s: any) =>
  String(s || "—")
    .replace("T", " ")
    .slice(0, 16);
api.onSessionEnd(() => {
  logged.value = false;
  profile.value = null;
  member.value = {
    communityId: null,
    pending: null,
  };
  directory.value = [];
  activities.value = [];
  claims.value = [];
  rewards.value = [];
  orders.value = [];
  pendingRedemptions.value = [];
  notices.value = [];
  announcements.value = [];
  ledger.value = {
    accounts: [],
    entries: [],
    carbonKg: 0,
  };
  images.value = {};
  photo.value = "";
  detail.value = null;
  password.value = "";
  username.value = "";
  displayName.value = "";
  tab.value = "首页";
});
async function run(work: () => Promise<any>) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  success.value = "";
  try {
    await work();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function refresh() {
  const [p, m, d, l, c, o, n, announcementsList] = await Promise.all([
    api.get("/me"),
    api.get("/me/membership"),
    api.get("/communities"),
    api.get("/me/ledger"),
    api.get("/me/claims"),
    loadOrders(),
    api.get("/me/notices"),
    api.get("/me/announcements"),
  ]);
  profile.value = p;
  displayName.value = p.displayName;
  member.value = m;
  directory.value = d;
  ledger.value = l;
  claims.value = c;
  orders.value = o;
  notices.value = n;
  announcements.value = announcementsList;
  if (m.communityId) {
    const [a, r] = await Promise.all([
      api.get("/me/activities"),
      api.get("/me/rewards"),
    ]);
    activities.value = a;
    rewards.value = r;
  } else {
    activities.value = [];
    rewards.value = [];
  }
}
async function loadOrders() {
  const owned = await api.get<Row[]>("/me/orders");
  api.reconcileRedemptions(owned as { rewardId: number; requestId: string }[]);
  orders.value = owned;
  pendingRedemptions.value = api.pendingRedemptions();
  return owned;
}
async function authenticate() {
  await run(async () => {
    if (!username.value.trim() || !password.value)
      throw new Error("请填写账号和密码");
    if (mode.value === "注册")
      await api.register(username.value.trim(), password.value);
    await api.login(username.value.trim(), password.value);
    logged.value = true;
    password.value = "";
    await refresh();
  });
}
async function open(type: string, row?: Row) {
  await run(async () => {
    detailType.value = type;
    photo.value = "";
    quantity.value = "";
    date.value = beijingDate();
    detail.value = row || {};
    if (type === "notices") {
      announcements.value = [];
      notices.value = [];
      const [published, personal] = await Promise.all([
        api.get<Row[]>("/me/announcements"),
        api.get<Row[]>("/me/notices"),
      ]);
      announcements.value = published;
      notices.value = personal;
    }
    if (type === "activity")
      detail.value = await api.get(`/me/activities/${row!.id}`);
    if (type === "reward") {
      detail.value = await api.get(`/me/rewards/${row!.id}`);
      if (detail.value?.hasImage) await loadImage(`/rewards/${row!.id}/image`);
    }
    if (type === "order") detail.value = await api.get(`/me/orders/${row!.id}`);
    if (type === "orders") await loadOrders();
  });
}
async function loadImage(path: string) {
  images.value[path] = await api.privateImage(path);
}
async function enroll() {
  await run(async () => {
    await api.request(`/me/activities/${detail.value!.id}/enrollments`, "POST");
    detail.value = await api.get(`/me/activities/${detail.value!.id}`);
    await refresh();
    success.value = "报名成功，可以提交行为凭证";
  });
}
async function submitClaim() {
  await run(async () => {
    await api.claim(detail.value!.id, quantity.value, date.value, photo.value);
    await refresh();
    detailType.value = "claims";
    detail.value = {};
    photo.value = "";
    success.value = "申报已提交，请等待社区审核";
  });
}
async function redeem(rewardId: number) {
  await run(async () => {
    let order: Row;
    try {
      order = await api.redeem(rewardId);
    } finally {
      pendingRedemptions.value = api.pendingRedemptions();
    }
    detailType.value = "order";
    detail.value = order;
    success.value = "兑换结果已确认，请查看订单状态和领取说明";
    try {
      await refresh();
    } catch (e) {
      if (logged.value)
        error.value = `兑换结果已确认，其他数据暂未刷新：${(e as Error).message}`;
      else success.value = "";
    }
  });
}
async function join(id: number) {
  await run(async () => {
    await api.request(`/communities/${id}/member-applications`, "POST");
    await refresh();
    success.value = "加入申请已提交";
  });
}
async function withdrawApplication() {
  const confirmed = await new Promise<boolean>(resolve => uni.showModal({
    title: "撤回归属申请", content: "确认撤回待审申请？原社区归属与积分不会改变。",
    confirmText: "确认撤回", success: r => resolve(!!r.confirm), fail: () => resolve(false)
  }));
  if (!confirmed) return;
  await run(async () => {
    await api.request(
      `/me/member-applications/${member.value.pending!.id}`,
      "DELETE",
    );
    await refresh();
    success.value = "申请已撤回";
  });
}
async function withdrawClaim(id: number) {
  await run(async () => {
    await api.request(`/me/claims/${id}`, "DELETE");
    await refresh();
    success.value = "申报已撤回";
  });
}
function close() {
  detail.value = null;
  images.value = {};
  photo.value = "";
  error.value = "";
  success.value = "";
}
onMounted(() => {
  if (logged.value) void run(refresh);
});
</script>

<template>
  <view class="shell">
    <view class="brandbar">
      <view class="brand-mark">碳</view>
      <view>
        <text class="brand">社区碳普惠</text>
      </view>
      <text class="edition">居民端</text>
    </view>
    <view v-if="!logged" class="auth">
      <view class="card">
        <view class="section-head">
          <text class="title">{{ mode }}</text>
          <button
            class="ui-button link"
            @click="mode = mode === '登录' ? '注册' : '登录'"
          >
            切换{{ mode === "登录" ? "注册" : "登录" }}
          </button>
        </view>
        <text class="label">账号</text>
        <input
          class="form-input"
          v-model="username"
          placeholder="3–64 位字母、数字或 _ . -"
          maxlength="64"
        />
        <text class="label">密码</text>
        <input
          class="form-input"
          v-model="password"
          password
          placeholder="请输入密码"
          maxlength="72"
          @confirm="authenticate"
        />
        <button
          class="ui-button primary"
          :disabled="busy"
          @click="authenticate"
        >
          {{ busy ? "正在连接…" : mode }}
        </button>
        <text class="note">注册成功后自动登录，加入社区即可参与活动。</text>
      </view>
    </view>
    <template v-else>
      <view class="page-head">
        <view>
          <text class="eyebrow">{{ communityName }}</text>
          <text class="page-title">
            {{ pageTitle }}
          </text>
        </view>
        <button
          class="ui-button small ghost"
          :disabled="busy"
          @click="detail ? close() : run(refresh)"
        >
          {{ detail ? "返回" : "刷新" }}
        </button>
      </view>
      <view v-if="busy" class="notice">正在处理，请稍候…</view>
      <template v-if="!detail">
        <template v-if="tab === '首页'">
          <view class="hero">
            <text class="eyebrow">我的低碳账户</text>
            <view class="balance">
              {{ member.balance ?? 0 }}
              <text>可用积分</text>
            </view>
            <view class="hero-bottom">
              <text>累计减排 {{ ledger.carbonKg }} kgCO₂e</text>
              <button class="ui-button light" @click="open('ledger')">
                查看账本 ↗
              </button>
            </view>
          </view>
          <view v-if="gate" class="card gate">
            <text class="title">{{
              member.pending ? "申请正在审核" : "找到你的社区"
            }}</text>
            <text>{{ gate }}</text>
            <button class="ui-button primary" @click="open('community')">
              {{ member.pending ? "查看申请" : "加入社区" }}
            </button>
          </view>
          <view class="quick-grid">
            <button class="ui-button" @click="open('overview')">
              <image class="quick-icon statistics-icon" src="/static/statistics.svg" mode="aspectFit" aria-hidden="true" />
              个人统计
            </button>
            <button class="ui-button" @click="open('claims')">
              <text class="quick-icon">✓</text>
              我的申报
            </button>
            <button class="ui-button" @click="open('orders')">
              <text class="quick-icon">▤</text>
              兑换订单
            </button>
            <button class="ui-button" @click="open('notices')">
              <text class="quick-icon">◉</text>
              社区公告
            </button>
          </view>
          <view class="section-head">
            <text class="title">一起行动</text>
            <button class="ui-button link" @click="tab = '活动'">
              全部活动 →
            </button>
          </view>
          <view v-if="!activities.length" class="empty">{{
            gate || "社区还没有发布活动，稍后再来看看。"
          }}</view>
          <view
            v-for="a in activities.slice(0, 3)"
            :key="a.id"
            class="card clickable"
            @click="open('activity', a)"
          >
            <view class="section-head">
              <text class="tag">{{ a.category }}</text>
              <text class="muted">{{
                a.enrollmentId ? "已报名" : status(a.status)
              }}</text>
            </view>
            <text class="title">{{ a.title }}</text>
            <text class="muted">报名截止 {{ time(a.signupDeadline) }}</text>
            <text class="arrow">查看活动 →</text>
          </view>
        </template>
        <template v-if="tab === '活动'">
          <text class="muted">参加身边的活动，让每一次行动留下记录。</text>
          <view v-if="!activities.length" class="empty">{{
            gate || "暂无活动"
          }}</view>
          <view
            v-for="a in activities"
            :key="a.id"
            class="card clickable"
            @click="open('activity', a)"
          >
            <view class="section-head">
              <text class="tag">{{ a.category }}</text>
              <text>{{ status(a.status) }}</text>
            </view>
            <text class="title">{{ a.title }}</text>
            <text class="muted"
              >{{ time(a.startsAt) }} 至 {{ time(a.endsAt) }}</text
            >
            <text class="arrow"
              >{{ a.enrollmentId ? "已报名 · 继续申报" : "了解并报名" }} →</text
            >
          </view>
        </template>
        <template v-if="tab === '兑换'">
          <view class="section-head">
            <text class="muted">可用 {{ member.balance ?? 0 }} 积分</text>
            <button class="ui-button link" @click="open('orders')">
              我的订单 →
            </button>
          </view>
          <view v-if="!rewards.length" class="empty">{{
            gate || "社区暂未上架奖品"
          }}</view>
          <view
            v-for="r in rewards"
            :key="r.id"
            class="card reward clickable"
            @click="open('reward', r)"
          >
            <view class="reward-icon">礼</view>
            <view class="grow">
              <text class="title">{{ r.name }}</text>
              <text class="muted">库存 {{ r.stock }}</text>
              <text class="points">
                {{ r.points }}
                积分
                <text class="arrow">查看 →</text>
              </text>
            </view>
          </view>
        </template>
        <template v-if="tab === '我的'">
          <view class="card profile-card">
            <view class="avatar">{{
              (profile?.displayName || "居").slice(0, 1)
            }}</view>
            <view>
              <text class="title">{{ profile?.displayName }}</text>
              <text class="muted">@{{ profile?.username }}</text>
            </view>
          </view>
          <view class="card menu">
            <button class="ui-button" @click="open('overview')">个人统计<text>›</text></button>
            <button class="ui-button" @click="open('delete')">注销账号<text>›</text></button>
            <button class="ui-button" @click="open('profile')">
              个人资料
              <text>›</text>
            </button>
            <button class="ui-button" @click="open('community')">
              我的社区
              <text>›</text>
            </button>
            <button class="ui-button" @click="open('claims')">
              申报与审核结果
              <text>›</text>
            </button>
            <button class="ui-button" @click="open('ledger')">
              积分与历史账本
              <text>›</text>
            </button>
            <button class="ui-button" @click="open('orders')">
              兑换与领取
              <text>›</text>
            </button>
            <button class="ui-button" @click="open('notices')">
              社区公告
              <text>›</text>
            </button>
          </view>
          <button
            class="ui-button ghost"
            :disabled="busy"
            @click="
              run(async () => {
                await api.logout();
              })
            "
          >
            退出登录
          </button>
        </template>
      </template>
      <template v-else>
        <template v-if="detailType === 'activity'">
          <view class="card">
            <text class="tag">{{ status(detail.status) }}</text>
            <text class="headline compact">{{ detail.title }}</text>
            <text class="body">{{ detail.description }}</text>
            <view class="divider" />
            <text class="label">活动时间（北京时间）</text>
            <text
              >{{ time(detail.startsAt) }} 至 {{ time(detail.endsAt) }}</text
            >
            <text class="label">报名截止</text>
            <text>{{ time(detail.signupDeadline) }}</text>
            <text class="label">凭证要求</text>
            <text>{{ detail.proofRequirement }}</text>
            <text class="label">积分规则 v{{ detail.version }}</text>
            <text>
              每
              {{ detail.unit }}
              减排
              {{ detail.coefficient }}
              kgCO₂e；基础
              {{ detail.basePoints }}
              分 + 每千克
              {{ detail.pointsPerKg }}
              分；日上限
              {{ detail.dailyLimit }}
              / 月上限
              {{ detail.monthlyLimit }}
              分。
            </text>
            <text class="note"
              >{{ detail.basis }}。积分按审核实际到账额计入。</text
            >
            <button
              v-if="!detail.enrollmentId"
              class="ui-button primary"
              :disabled="busy || detail.status !== 'PUBLISHED'"
              @click="enroll"
            >
              报名活动
            </button>
            <text v-else class="tag">{{
              status(detail.enrollmentStatus)
            }}</text>
          </view>
          <view
            v-if="detail.enrollmentId && detail.status === 'PUBLISHED'"
            class="card"
          >
            <text class="title">提交行为凭证</text>
            <text class="label">实际数量（{{ detail.unit }}）</text>
            <input
              class="form-input"
              v-model="quantity"
              type="digit"
              placeholder="填写实际发生数量"
            />
            <text class="label">行为日期（北京时间）</text>
            <picker
              mode="date"
              :value="date"
              :end="beijingDate()"
              @change="date = $event.detail.value"
            >
              <view class="date-input">{{ date }} ▾</view>
            </picker>
            <button
              class="ui-button ghost"
              :disabled="busy"
              @click="
                run(async () => {
                  photo = await api.choosePhoto();
                })
              "
            >
              {{ photo ? "重新选择照片" : "选择凭证照片" }}
            </button>
            <image v-if="photo" :src="photo" mode="widthFix" class="proof" />
            <text class="note">驳回后可重新填写数量、日期和凭证提交。</text>
            <button
              class="ui-button primary"
              :disabled="busy || !photo || !quantity"
              @click="submitClaim"
            >
              提交申报
            </button>
          </view>
        </template>
        <template v-if="detailType === 'claims'">
          <view v-if="!claims.length" class="empty"
            >暂无申报，先到活动页报名并提交凭证。</view
          >
          <view v-for="c in claims" :key="c.id" class="card">
            <view class="section-head">
              <text class="title">{{ c.activityTitle }}</text>
              <text class="tag">{{ status(c.status) }}</text>
            </view>
            <text class="muted"
              >申报 #{{ c.id }} · {{ c.behaviorDate }} · {{ c.quantity }}
              {{ c.unit }}</text
            >
            <view v-if="c.status === 'APPROVED'" class="result">
              <text>实际到账 {{ c.awardedPoints }} 积分</text>
              <text>减排 {{ c.carbonKg }} kgCO₂e</text>
            </view>
            <text v-else class="note"
              >审核通过后显示实际入账积分与减排量。</text
            >
            <text v-if="c.reason" class="reason">审核说明：{{ c.reason }}</text>
            <button
              v-if="c.proofId && !images['/proofs/' + c.proofId]"
              class="ui-button ghost"
              @click="run(() => loadImage('/proofs/' + c.proofId))"
            >
              查看我的凭证
            </button>
            <image
              v-if="images['/proofs/' + c.proofId]"
              :src="images['/proofs/' + c.proofId]"
              mode="widthFix"
              class="proof"
            />
            <button
              v-if="c.status === 'PENDING'"
              class="ui-button ghost"
              :disabled="busy"
              @click="withdrawClaim(c.id)"
            >
              撤回申报
            </button>
            <button
              v-if="c.status === 'REJECTED'"
              class="ui-button primary"
              @click="open('activity', { id: c.activityId })"
            >
              修改并重新申报
            </button>
          </view>
        </template>
        <template v-if="detailType === 'ledger'">
          <view class="hero">
            <text>累计减排</text>
            <view class="balance">
              {{ ledger.carbonKg }}
              <text>kgCO₂e</text>
            </view>
          </view>
          <text class="title spaced">我的社区账户</text>
          <view v-if="!ledger.accounts.length" class="empty"
            >加入社区后会建立积分账户。</view
          >
          <view v-for="a in ledger.accounts" :key="a.membershipId" class="card">
            <view class="section-head">
              <text class="title">{{ a.communityName }}</text>
              <text class="tag">{{ a.active ? "当前账户" : "历史只读" }}</text>
            </view>
            <text>{{ a.balance }} 积分</text>
            <text class="muted"
              >加入 {{ time(a.joinedAt) }}
              {{ a.endedAt ? " · 转出 " + time(a.endedAt) : "" }}</text
            >
          </view>
          <text class="title spaced">积分流水</text>
          <view v-if="!ledger.entries.length" class="empty">暂无积分流水</view>
          <view v-for="e in ledger.entries" :key="e.id" class="card">
            <view class="section-head">
              <text>
                {{ sourceTitle(e.sourceType) }}
              </text>
              <text class="points"
                >{{ e.delta > 0 ? "+" : "" }}{{ e.delta }}</text
              >
            </view>
            <text>{{ e.reason || "积分变动" }}</text>
            <text class="muted"
              >{{ time(e.createdAt) }} · 账户 #{{ e.membershipId }} · 余额
              {{ e.balanceAfter }}</text
            >
            <text v-if="e.sourceType === 'CLAIM'" class="note"
              >理论 {{ e.theoreticalPoints }} 分，实际 {{ e.delta }} 分 · 减排
              {{ e.carbonKg }} kgCO₂e</text
            >
          </view>
        </template>
        <template v-if="detailType === 'reward'">
          <view class="card">
            <image
              v-if="images['/rewards/' + detail.id + '/image']"
              :src="images['/rewards/' + detail.id + '/image']"
              mode="widthFix"
              class="proof"
            />
            <text class="headline compact">{{ detail.name }}</text>
            <text class="points">{{ detail.points }} 积分</text>
            <text>{{ detail.description }}</text>
            <text class="label">库存 {{ detail.stock }}</text>
            <text class="label">领取说明</text>
            <text>{{ detail.instructions }}</text>
            <text class="note"
              >兑换后先审核，通过后可到场领取。当前余额
              {{ member.balance ?? 0 }} 积分。</text
            >
            <text v-if="api.pendingRedemption(detail.id)" class="reason"
              >上次提交结果尚未确认；继续提交将沿用原编号，避免重复扣分。</text
            >
            <button
              class="ui-button primary"
              :disabled="
                busy ||
                (!api.pendingRedemption(detail.id) &&
                  (detail.stock < 1 ||
                    Number(member.balance || 0) < detail.points))
              "
              @click="redeem(detail.id)"
            >
              {{
                api.pendingRedemption(detail.id) ? "继续确认原兑换" : "确认兑换"
              }}
            </button>
          </view>
        </template>
        <template v-if="detailType === 'orders'">
          <view v-for="p in pendingRedemptions" :key="p.requestId" class="card">
            <text class="title">待确认的兑换 · 奖品 #{{ p.rewardId }}</text>
            <text class="note"
              >上次提交结果尚未确认。即使奖品已下架，也可沿用原编号继续确认。</text
            >
            <button
              class="ui-button primary"
              :disabled="busy"
              @click="redeem(p.rewardId)"
            >
              继续确认原兑换
            </button>
          </view>
          <view
            v-if="!orders.length && !pendingRedemptions.length"
            class="empty"
            >还没有兑换订单</view
          >
          <view
            v-for="o in orders"
            :key="o.id"
            class="card clickable"
            @click="open('order', o)"
          >
            <view class="section-head">
              <text class="title">{{ o.rewardName }}</text>
              <text class="tag">{{ status(o.status) }}</text>
            </view>
            <text>订单 #{{ o.id }} · {{ o.points }} 积分</text>
            <text class="muted">{{ time(o.createdAt) }}</text>
            <text class="arrow">查看领取详情 →</text>
          </view>
        </template>
        <template v-if="detailType === 'order'">
          <view class="card">
            <text class="tag">{{ status(detail.status) }}</text>
            <text class="headline compact">{{ detail.rewardName }}</text>
            <text>订单编号 #{{ detail.id }}</text>
            <text>{{ detail.points }} 积分 · {{ time(detail.createdAt) }}</text>
            <text class="label">领取说明</text>
            <text>{{ detail.instructions }}</text>
            <text v-if="detail.status === 'READY'" class="result"
              >请到指定地点出示此订单，由社区工作人员核对发放。</text
            >
            <text v-if="detail.status === 'PENDING'" class="note"
              >社区正在审核您的兑换申请，请稍后刷新。</text
            >
            <text
              v-if="['CANCELLED', 'REJECTED'].includes(detail.status)"
              class="note"
              >积分与库存由系统退回，请在账本查看退款。</text
            >
            <view v-for="h in detail.history || []" :key="h.id" class="history">
              <text
                >{{ status(h.toStatus || h.status) }} ·
                {{ time(h.createdAt) }}</text
              >
              <text>{{ h.reason }}</text>
            </view>
          </view>
        </template>
        <template v-if="detailType === 'community'">
          <view class="card">
            <text class="title">{{ communityName }}</text>
            <text v-if="gate">{{ gate }}</text>
            <text v-else
              >当前可用
              {{ member.balance }} 积分。社区活动和奖品按当前归属展示。</text
            >
            <button
              v-if="member.pending"
              class="ui-button ghost"
              :disabled="busy"
              @click="withdrawApplication"
            >
              撤回{{ member.pending?.applicationType === "TRANSFER" ? "转入" : "加入" }}申请
            </button>
          </view>
          <TransferPanel :api="api" :membership="member" :directory="directory" :reload="refresh" @history="open('ledger')" />
          <text v-if="!member.communityId" class="title spaced">社区目录</text>
          <view v-if="!directory.length" class="empty">暂无已入驻社区</view>
          <view v-for="c in member.communityId ? [] : directory" :key="c.id" class="card">
            <text class="title">{{ c.name }}</text>
            <text>{{ c.description }}</text>
            <button
              v-if="!member.communityId"
              class="ui-button primary"
              :disabled="busy || !!member.pending"
              @click="join(c.id)"
            >
              {{
                member.pending?.communityId === c.id ? "等待审批" : "申请加入"
              }}
            </button>
          </view>
        </template>
        <DeletePanel v-if="detailType === 'delete'" :api="api" />
        <OverviewPanel v-if="detailType === 'overview'" :api="api" :accounts="ledger.accounts" />
        <template v-if="detailType === 'notices'">
          <text class="title spaced">当前社区公告</text>
          <view v-if="!announcements.length" class="empty">当前社区暂无已发布公告</view>
          <view v-for="n in announcements" :key="'announcement-'+n.id" class="card">
            <text class="title">{{ n.title }}</text>
            <text class="body announcement-content">{{ n.content }}</text>
            <text class="muted">{{ time(n.publishedAt) }}</text>
          </view>
          <text class="title spaced">我的活动通知</text>
          <view v-if="!notices.length" class="empty">暂无个人活动通知</view>
          <view v-for="n in notices" :key="n.id" class="card">
            <text class="body">{{ n.message }}</text>
            <text class="muted">{{ time(n.createdAt) }}</text>
          </view>
        </template>
        <template v-if="detailType === 'profile'">
          <view class="card">
            <text class="label">账号</text>
            <text>{{ profile?.username }}</text>
            <text class="label">显示名称</text>
            <input
              class="form-input"
              v-model="displayName"
              maxlength="64"
              placeholder="填写显示名称"
            />
            <button
              class="ui-button primary"
              :disabled="busy || !displayName.trim()"
              @click="
                run(async () => {
                  profile = await api.request('/me', 'PATCH', {
                    displayName: displayName.trim(),
                  });
                  success = '资料已保存';
                })
              "
            >
              保存资料
            </button>
          </view>
        </template>
      </template>
      <view class="bottom-nav">
        <button
          class="ui-button"
          v-for="(t, i) in tabs"
          :key="t"
          :class="{ active: tab === t && !detail }"
          @click="
            close();
            tab = t;
          "
        >
          <text class="nav-icon">{{ ["⌂", "♧", "◇", "○"][i] }}</text>
          {{ t }}
        </button>
      </view>
    </template>
    <view v-if="error" class="feedback error" role="alert">
      <text>{{ error }}</text>
      <button class="ui-button link" @click="error = ''">关闭</button>
    </view>
    <view
      v-if="success"
      class="feedback ok"
      role="status"
      @click="success = ''"
      >{{ success }}</view
    >
  </view>
</template>

