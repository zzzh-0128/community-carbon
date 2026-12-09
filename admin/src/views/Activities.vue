<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, statusNames } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const base = '/admin/communities/' + props.community
const path = base + '/activities'
const rows = ref([]), rules = ref([]), dialog = ref(false), rosterOpen = ref(false), roster = ref([])
const rosterTitle = ref(''), editing = ref(null), saving = ref(false)
const empty = {title:'',description:'', startsAt:'', endsAt:'', signupDeadline:'',proofRequirement:'',ruleVersionId:null}
const form = reactive({...empty})
const selectedRule = computed(() => rules.value.find(r => r.id===form.ruleVersionId))
async function load() { [rows.value,rules.value] = await Promise.all([api.get(path),api.get(base+'/rules')]) }
function open(row) {
  editing.value = row?.id ?? null
  for (const key of Object.keys(empty)) form[key] = row?.[key] ?? empty[key]
  dialog.value = true
}
async function save() {
  if (saving.value) return
  if (!form.ruleVersionId) return ElMessage.warning('请选择适用规则')
  if (form.startsAt >= form.endsAt || form.signupDeadline > form.endsAt) return ElMessage.warning('请核对活动和报名时间')
  saving.value = true
  try {
    if (editing.value) await api.put(path+'/'+editing.value,form)
    else await api.post(path,form)
    dialog.value = false
    ElMessage.success('活动已保存')
    await load()
  } catch {} finally { saving.value = false }
}
async function cancel(row) {
  try {
    await ElMessageBox.confirm('取消后将停止报名与申报，已提交的凭证可继续审核。','取消「'+row.title+'」',{confirmButtonText:'确认取消',cancelButtonText:'保留活动',type:'warning'})
    await api.post(path+'/'+row.id+'/cancel')
    await load()
  } catch {}
}
async function list(row) {
  try {
    roster.value = await api.get(path+'/'+row.id+'/enrollments')
    rosterTitle.value = row.title + ' · 报名名单'
    rosterOpen.value = true
  } catch {}
}
onMounted(() => load().catch(()=>{}))
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>社区活动</h2><el-button type="primary" :disabled="!rules.length" @click="open()">发布活动</el-button></div>
    <p v-if="!rules.length">请先在「积分规则」中制定规则并填写系数依据。</p>
    <el-table :data="rows" empty-text="暂无活动">
      <el-table-column prop="title" label="活动名称" min-width="140" />
      <el-table-column label="活动时间（北京时间）" min-width="168"><template #default="{row}">{{ row.startsAt.replace('T',' ') }} 至 {{ row.endsAt.replace('T',' ') }}</template></el-table-column>
      <el-table-column label="报名截止" min-width="145"><template #default="{row}">{{ row.signupDeadline.replace('T',' ') }}</template></el-table-column>
      <el-table-column prop="category" label="类别" min-width="90" />
      <el-table-column label="状态" width="84"><template #default="{row}">{{ row.status==='CANCELLED'?'已取消':'已发布' }}</template></el-table-column>
      <el-table-column label="操作" min-width="170"><template #default="{row}"><el-button link @click="list(row)">名单</el-button><template v-if="row.status!=='CANCELLED'"><el-button link type="primary" @click="open(row)">编辑</el-button><el-button link type="danger" @click="cancel(row)">取消</el-button></template></template></el-table-column>
    </el-table>
  </section>
  <el-dialog v-model="dialog" :title="editing?'编辑活动':'发布活动'" width="560">
    <form class="form-grid" @submit.prevent="save">
      <label>活动名称<el-input v-model="form.title" required maxlength="120" /></label>
      <label>活动说明<el-input v-model="form.description" type="textarea" required maxlength="2000" /></label>
      <label>开始时间（北京时间）<el-input v-model="form.startsAt" type="datetime-local" step="1" required /></label>
      <label>结束时间（北京时间）<el-input v-model="form.endsAt" type="datetime-local" step="1" required /></label>
      <label>报名截止（北京时间）<el-input v-model="form.signupDeadline" type="datetime-local" step="1" required /></label>
      <label>所需凭证<el-input v-model="form.proofRequirement" required maxlength="500" /></label>
      <label>适用规则版本<el-select v-model="form.ruleVersionId" placeholder="选择规则"><el-option v-for="r in rules" :key="r.id" :value="r.id" :label="r.category+' · V'+r.version+'（'+r.unit+'）'" /></el-select></label>
      <p v-if="selectedRule">每{{selectedRule.unit}}减排 {{selectedRule.coefficient}} kgCO₂e。依据：{{selectedRule.basis}}</p>
      <el-button type="primary" native-type="submit" :loading="saving">{{ editing?'保存修改':'发布活动' }}</el-button>
    </form>
  </el-dialog>
  <el-dialog v-model="rosterOpen" :title="rosterTitle" width="640">
    <el-table :data="roster" empty-text="暂无居民报名">
      <el-table-column prop="displayName" label="居民" /><el-table-column prop="username" label="账号" />
      <el-table-column label="报名状态"><template #default="{row}">{{ row.status==='ACTIVE'?'已报名':'已取消' }}</template></el-table-column>
      <el-table-column label="最近申报"><template #default="{row}">{{ statusNames[row.claimStatus] || '未申报' }}</template></el-table-column>
    </el-table>
  </el-dialog>
</template>
