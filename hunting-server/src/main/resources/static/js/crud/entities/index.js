import { userEntity } from './user.js';
import { accountEntity } from './account.js';
import { channelEntity } from './channel.js';
import { edgeNodeEntity } from './edge-node.js';
import { taskEntity } from './task.js';
import { candidateEntity } from './candidate.js';
import { scheduledTaskEntity } from './scheduled-task.js';
import { groovyScriptEntity } from './groovy-script.js';

/** 资源路径 -> 实体配置，与 table[data-crud-resource] 对应。 */
export const CRUD = {
    '/admin/api/users': userEntity,
    '/admin/api/accounts': accountEntity,
    '/admin/api/channels': channelEntity,
    '/admin/api/edge-nodes': edgeNodeEntity,
    '/admin/api/tasks': taskEntity,
    '/admin/api/candidates': candidateEntity,
    '/admin/api/scheduled-tasks': scheduledTaskEntity,
    '/admin/api/groovy-scripts': groovyScriptEntity
};
