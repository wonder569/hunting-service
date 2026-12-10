return [
    name: 'now-groovy',
    description: '返回服务器当前时间',
    inputSchema: [type: 'object', properties: [:]],
    handler: { args ->
        [now: new Date().format('yyyy-MM-dd HH:mm:ss')]
    }
]
