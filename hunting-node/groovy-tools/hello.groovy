return [
    name: 'hello-groovy',
    description: 'Groovy 脚本问候工具（可热更新）',
    inputSchema: [
        type: 'object',
        properties: [
            name: [type: 'string', description: '要问候的人']
        ],
        required: ['name']
    ],
    handler: { args ->
        "Hello, ${args.name ?: 'world'}! 来自 Groovy 脚本 v1"
    }
]
