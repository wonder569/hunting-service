<template>
  <AppPage>
    <p>系统核心功能是基于Groovy Script 实现，已经接入AI帮写帮修等功能，但使用需要参考以下说明</p>
    <p>1. 定义 mcp-server 时，返回值建议直接返回元素数据，不需要封装，如: </p>
    <pre>
      <code>
        return [
          name: 'test-mul-tool',
          description: '测试多Tool调用',
          inputSchema: [
            type: 'object',
            properties: [ keyword: [type: 'string', description: '关键词']],
            required: ['keyword']
          ],
          handler: { Map args ->
            def payload = tools.call("health-check", [msg: args?.msg ?: keyword])
            return payload
          }
        ]
      </code>
    </pre>
    <p>2. 编写Groovy Tools 时，输入的选择器可以步骤描述，建议在控制台先测试使用</p>
    <p>3. 目前mcp-server支持tool自调用，但是需要注意使用方式(browserManage.with闭包内禁止也不能嵌套tool调用)，如：</p>
    <pre>
      <code>
        return [
            name: 'img-search',
            description: '按关键词搜索百度图片，返回图片列表（每项包含 src 与 alt）',
            inputSchema: [
                type: 'object',
                properties: [
                    keyword: [type: 'string', description: '关键词']
                ],
                required: ['keyword']
            ],
            handler: { Map args ->
                def opData1 = browserManage.with(account, channel) { op ->
                    def data = []
                    // 描述操作浏览器获取数据的逻辑
                    return data
                }
                def payload1 = tools.call("工具名称", [opData1: opData1])
                def payload2 = tools.call("工具名称2", [opData2: opData2])
                return payload2
            }
        ]
      </code>
    </pre>
  </AppPage>
</template>
<script setup lang="ts">
import AppPage from '@/components/AppPage.vue'
</script>