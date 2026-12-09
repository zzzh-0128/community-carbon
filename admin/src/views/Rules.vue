<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const path = '/admin/communities/' + props.community + '/rules'
const rows = ref([]), dialog = ref(false), editing = ref(null), saving = ref(false)
const empty = { category:'', unit:'', coefficient:'', basis:'', basePoints:0, pointsPerKg:'', dailyLimit:0, monthlyLimit:0 }
const form = reactive({ ...empty })
async function load() { rows.value = await api.get(path) }
function open(row) {
  editing.value = row?.id ?? null
  for (const key of Object.keys(empty)) form[key] = row?.[key] ?? empty[key]
  dialog.value = true
}
async function save() {
  if (saving.value) return
  saving.value = true
  try {
    if (editing.value) await api.put(path + '/' + editing.value,form)
    else await api.post(path,form)
    dialog.value = false
    ElMessage.success('规则版本已保存')
    await load()
  } catch {} finally { saving.value = false }
}
onMounted(() => load().catch(()=>{}))
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>社区规则版本</h2><el-button type="primary" @click="open()">制定规则</el-button></div>
    <el-table :data="rows" empty-text="暂无积分规则">
      <el-table-column prop="category" label="行为类别" min-width="110" />
      <el-table-column prop="version" label="版本" width="70" />
      <el-table-column label="减排系数" min-width="145"><template #default="{row}">{{ row.coefficient }} kgCO₂e / {{ row.unit }}</template></el-table-column>
      <el-table-column prop="basis" label="公示依据" min-width="170" />
      <el-table-column label="积分计算" min-width="140"><template #default="{row}">基础 {{ row.basePoints }} 分，每千克 {{ row.pointsPerKg }} 分</template></el-table-column>
      <el-table-column label="日 / 月上限" min-width="98"><template #default="{row}">{{ row.dailyLimit }} / {{ row.monthlyLimit }}</template></el-table-column>
      <el-table-column label="操作" width="95"><template #default="{row}"><el-button v-if="row.current" link type="primary" @click="open(row)">修订规则</el-button></template></el-table-column>
    </el-table>
  </section>
  <el-dialog v-model="dialog" :title="editing ? '修订规则并创建新版本' : '制定积分规则'" width="560">
    <form class="form-grid" @submit.prevent="save">
      <label>行为类别<el-input v-model="form.category" maxlength="80" required /></label>
      <label>申报单位<el-input v-model="form.unit" maxlength="24" placeholder="例如：公里" required /></label>
      <label>单位行为减排系数（kgCO₂e）<el-input v-model="form.coefficient" type="number" min="0.000001" max="9999.999999" step="0.000001" required /></label>
      <label>系数来源和公示依据<el-input v-model="form.basis" type="textarea" maxlength="1000" required /></label>
      <label>基础积分<el-input v-model="form.basePoints" type="number" min="0" max="1000000000" step="1" required /></label>
      <label>每千克减排量积分<el-input v-model="form.pointsPerKg" type="number" min="0" max="9999.999" step="0.001" required /></label>
      <label>每人每日上限（分）<el-input v-model="form.dailyLimit" type="number" min="0" max="1000000000" step="1" required /></label>
      <label>每人每月上限（分）<el-input v-model="form.monthlyLimit" type="number" min="0" max="1000000000" step="1" required /></label>
      <el-button type="primary" native-type="submit" :loading="saving">保存规则版本</el-button>
    </form>
  </el-dialog>
</template>
