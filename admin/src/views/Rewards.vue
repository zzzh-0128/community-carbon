<script setup>
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api.js'
const props = defineProps({ community: { type: Number, required: true } })
const path = '/admin/communities/' + props.community + '/rewards'
const rows = ref([]), dialog = ref(false), saving = ref(false), editing = ref(null), image = ref(null), preview = ref('')
const expectedStock = ref(null)
const empty = { name:'', description:'', points:1, stock:0, onShelf:false, instructions:'' }
const form = reactive({...empty})
async function load() { rows.value = await api.get(path) }
function clearPreview() { if (preview.value) URL.revokeObjectURL(preview.value); preview.value = '' }
async function open(row) {
  editing.value = row?.id ?? null
  expectedStock.value = row?.stock ?? null
  for (const key of Object.keys(empty)) form[key] = row?.[key] ?? empty[key]
  form.onShelf = !!form.onShelf
  image.value = null; clearPreview(); dialog.value = true
  if (row?.hasImage) {
    try { preview.value = URL.createObjectURL(await api.get('/rewards/'+row.id+'/image',{responseType:'blob'})) } catch {}
  }
}
function choose(event) {
  const file = event.target.files?.[0]
  if (!file) return
  if (!['image/png','image/jpeg'].includes(file.type) || file.size > 5*1024*1024) {
    event.target.value = ''; return ElMessage.warning('请选择 5MB 以内的 PNG 或 JPEG 图片')
  }
  clearPreview(); image.value = file; preview.value = URL.createObjectURL(file)
}
async function save() {
  if (saving.value) return
  if (!Number.isSafeInteger(form.points) || form.points < 1 || !Number.isSafeInteger(form.stock) || form.stock < 0) return ElMessage.warning('积分须为正整数，库存须为非负整数')
  saving.value = true
  try {
    const saved = editing.value ? await api.put(path+'/'+editing.value,{...form,expectedStock:expectedStock.value}) : await api.post(path,form)
    editing.value = saved.id
    expectedStock.value = form.stock
    if (image.value) {
      const body = new FormData(); body.append('file',image.value)
      await api.post(path+'/'+editing.value+'/image',body)
      image.value = null
    }
    dialog.value = false; ElMessage.success('奖品已保存'); await load()
  } catch {} finally { saving.value = false }
}
async function shelf(row) {
  try { await api.post(path+'/'+row.id+'/shelf',{onShelf:!row.onShelf}); await load() } catch {}
}
onMounted(() => load().catch(()=>{}))
onUnmounted(clearPreview)
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>社区实物奖品</h2><el-button type="primary" @click="open()">新增奖品</el-button></div>
    <p>每次兑换一件。订单保留兑换时的积分和领取说明；编辑库存填写当前可兑换件数。</p>
    <el-table :data="rows" empty-text="暂无奖品">
      <el-table-column prop="name" label="奖品" min-width="140" />
      <el-table-column prop="points" label="所需积分" width="100" /><el-table-column prop="stock" label="可用库存" width="100" />
      <el-table-column label="状态" width="90"><template #default="{row}">{{ row.onShelf ? '已上架' : '已下架' }}</template></el-table-column>
      <el-table-column prop="instructions" label="领取说明" min-width="180" />
      <el-table-column label="操作" width="150"><template #default="{row}"><el-button link type="primary" @click="open(row)">编辑</el-button><el-button link @click="shelf(row)">{{ row.onShelf?'下架':'上架' }}</el-button></template></el-table-column>
    </el-table>
  </section>
  <el-dialog v-model="dialog" :title="editing?'编辑奖品':'新增奖品'" width="560">
    <form class="form-grid" @submit.prevent="save">
      <label>奖品名称<el-input v-model="form.name" required maxlength="120" /></label>
      <label>奖品说明<el-input v-model="form.description" type="textarea" required maxlength="2000" /></label>
      <label>所需积分<el-input-number v-model="form.points" :min="1" :max="Number.MAX_SAFE_INTEGER" :precision="0" :step="1" step-strictly /></label>
      <label>当前可用库存<el-input-number v-model="form.stock" :min="0" :max="Number.MAX_SAFE_INTEGER" :precision="0" :step="1" step-strictly /></label>
      <label>领取说明<el-input v-model="form.instructions" type="textarea" required maxlength="2000" /></label>
      <label>图片（PNG/JPEG，最多 5MB）<input :key="editing+'-'+dialog" type="file" accept="image/png,image/jpeg" @change="choose" /></label>
      <img v-if="preview" :src="preview" alt="奖品预览" style="max-width:240px;max-height:180px;object-fit:contain" />
      <label><el-switch v-model="form.onShelf" active-text="上架供居民兑换" /></label>
      <el-button type="primary" native-type="submit" :loading="saving">保存奖品</el-button>
    </form>
  </el-dialog>
</template>
