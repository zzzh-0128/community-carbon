<script setup>
import { ref, onMounted } from 'vue'
import { api } from '../api.js'
const props=defineProps({community:{type:Number,required:true}})
const rows=ref([])
async function load(){rows.value=await api.get('/admin/communities/'+props.community+'/operation-logs')}
onMounted(()=>load().catch(()=>{}))
</script>
<template>
  <section class="panel">
    <div class="panel-head"><h2>本社区操作日志</h2><el-button @click="load().catch(()=>{})">刷新</el-button></div>
    <el-table :data="rows" empty-text="暂无操作日志">
      <el-table-column prop="createdAt" label="时间" min-width="175" />
      <el-table-column prop="actorName" label="操作人" min-width="100" />
      <el-table-column prop="actorId" label="账号编号" width="90" />
      <el-table-column prop="action" label="操作" min-width="170" />
      <el-table-column prop="resourceType" label="资源类型" min-width="130" />
      <el-table-column prop="resourceId" label="资源编号" width="90" />
      <el-table-column prop="reason" label="原因" min-width="200" />
    </el-table>
  </section>
</template>
