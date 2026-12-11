/** 实体注册表：页面入口按 key 取用配置。 */
import taskEntity from './task.jsx';
import userEntity from './user.jsx';
import accountEntity from './account.jsx';
import candidateEntity from './candidate.jsx';
import channelEntity from './channel.jsx';
import edgeNodeEntity from './edge-node.jsx';
import groovyScriptEntity from './groovy-script.jsx';

export const ENTITIES = {
    tasks: taskEntity,
    users: userEntity,
    accounts: accountEntity,
    candidates: candidateEntity,
    channels: channelEntity,
    'edge-nodes': edgeNodeEntity,
    'groovy-scripts': groovyScriptEntity
};
