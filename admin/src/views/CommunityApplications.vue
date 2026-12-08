<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api, statusNames, statusTypes } from '../api.js'

const props = defineProps({ platform: Boolean })
const base = props.platform ? '/platform/community-applications' : '/community-applications'
const entries = ref([])
const loading = ref(false)
const saving = ref(false)
const review = ref(null)
const approved = ref(true)
const reason = ref('')
const draft = reactive({ name: '', description: '', contact: '' })
const pending = computed(() => entries.value.some(row => row.status === 'PENDING'))

async function refresh() {
  loading.value = true
  try { entries.value = await api.get(base) }
  finally { loading.value = false }
}
async function submit() {
  if (saving.value) return
  saving.value = true
  try {
    await api.post(base, draft)
    Object.assign(draft, { name: '', description: '', contact: '' })
    ElMessage.success('入驻申请已提交')
    await refresh()
  } catch {} finally { saving.value = false }
}
function startReview(row) {
  review.value = row
  approved.value = true
  reason.value = ''
}
async function decide() {
  if (saving.value || !review.value) return
  saving.value = true
  try {
    await api.post(base + '/' + review.value.id + '/decision', {
      approved: approved.value, reason: approved.value ? '' : reason.value.trim()
    })
    review.value = null
    ElMessage.success('审核结果已保存')
    await refresh()
  } catch {} finally { saving.value = false }
}
onMounted(() => refresh().catch(() => {}))
</script>

<template>
  <section v-if="!platform" class="panel">
    <div class="panel-head"><h2>提交社区入驻申请</h2></div>
    <p v-if="pending">已提交的申请正在审核中。</p>
    <form v-else class="form-grid" @submit.prevent="submit">
      <label>社区名称<el-input v-model.trim="draft.name" required maxlength="100" /></label>
      <label>社区说明<el-input v-model.trim="draft.description" type="textarea" :rows="3" required maxlength="1000" /></label>
      <label>联系方式<el-input v-model.trim="draft.contact" required maxlength="160" /></label>
      <el-button type="primary" native-type="submit" :loading="saving" :disabled="loading || !draft.name || !draft.contact || !draft.description">提交申请</el-button>
    </form>
  </section>
  <section class="panel">
    <div class="panel-head"><h2>{{ platform ? '社区入驻申请' : '申请记录' }}</h2><el-button @click="refresh().catch(()=>{})" :disabled="loading">刷新列表</el-button></div>
    <el-table v-loading="loading" :data="entries" empty-text="暂无入驻申请" row-key="id">
      <el-table-column prop="name" label="社区名称" min-width="130" />
      <el-table-column prop="description" label="社区说明" min-width="150" />
      <el-table-column prop="contact" label="联系方式" min-width="120" />
      <el-table-column label="状态" width="95"><template #default="{row}"><el-tag :type="statusTypes[row.status]">{{ statusNames[row.status] }}</el-tag></template></el-table-column>
      <el-table-column prop="reason" label="驳回原因" min-width="110" />
      <el-table-column v-if="platform" label="操作" width="85"><template #default="{row}"><el-button v-if="row.status==='PENDING'" link type="primary" @click="startReview(row)">审核</el-button></template></el-table-column>
    </el-table>
  </section>
  <el-dialog :model-value="!!review" title="审核入驻申请" width="460px" @close="review=null">
    <form v-if="review" class="review" @submit.prevent="decide">
      <strong>{{ review.name }}</strong>
      <el-radio-group v-model="approved" aria-label="审核结果"><el-radio :value="true">通过</el-radio><el-radio :value="false">驳回</el-radio></el-radio-group>
      <label v-if="!approved">驳回原因<el-input v-model.trim="reason" required maxlength="500" type="textarea" /></label>
      <el-button type="primary" native-type="submit" :loading="saving" :disabled="!approved && !reason">确认审核</el-button>
    </form>
  </el-dialog>
</template>
