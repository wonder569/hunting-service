/** 任务管理页面模块。 */
import taskEntity from '../entities/task.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={taskEntity} />;
    }
};
