<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
const props=defineProps({community:{type:Number,required:true}})
const path='/admin/communities/'+props.community+'/announcements'
const rows=ref([]), dialog=ref(false), busy=ref(false), id=ref(null)
const form=reactive({title:'',content:''})
async function load(){rows.value=await api.get(path)}
function edit(row){id.value=row?.id??null;form.title=row?.title??'';form.content=row?.content??'';dialog.value=true}
async function save(){
  if(busy.value)return
  busy.value=true
  try {if(id.value)await api.put(path+'/'+id.value,form);else await api.post(path,form);dialog.value=false;ElMessage.success('已保存草稿，请发布后供居民查看');await load()}catch{}finally{busy.value=false}
}
async function publish(row){try{await api.post(path+'/'+row.id+'/publish');await load();ElMessage.success('公告已发布')}catch{}}
async function remove(row){try{await ElMessageBox.confirm('删除后居民将无法查看此公告。','删除公告');await api.delete(path+'/'+row.id);await load()}catch{}}
onMounted(()=>load().catch(()=>{}))
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>本社区公告</h2><el-button type="primary" @click="edit(null)">新建公告</el-button></div>
    <p>草稿仅管理员可见。修改已发布公告后需重新发布；居民只查看当前所属社区的已发布公告。</p>
    <el-table :data="rows" empty-text="暂无公告">
      <el-table-column prop="title" label="标题" min-width="180" />
      <el-table-column label="状态" width="100"><template #default="{row}">{{ row.status==='DRAFT'?'草稿':'已发布' }}</template></el-table-column>
      <el-table-column prop="publishedAt" label="发布时间" min-width="180" />
      <el-table-column label="操作" min-width="200"><template #default="{row}">
        <el-button link @click="edit(row)">编辑</el-button><el-button v-if="row.status==='DRAFT'" link type="primary" @click="publish(row)">发布</el-button><el-button link type="danger" @click="remove(row)">删除</el-button>
      </template></el-table-column>
    </el-table>
  </section>
  <el-dialog v-model="dialog" title="编辑公告" width="650">
    <form @submit.prevent="save">
      <label>标题<el-input v-model="form.title" maxlength="120" required show-word-limit /></label>
      <label>正文<el-input v-model="form.content" type="textarea" :rows="8" maxlength="10000" required show-word-limit /></label>
      <el-button type="primary" native-type="submit" :loading="busy">保存草稿</el-button>
    </form>
  </el-dialog>
</template>
<style scoped>label{display:block;margin-bottom:20px}p{color:#64756c;font-size:14px}</style>
