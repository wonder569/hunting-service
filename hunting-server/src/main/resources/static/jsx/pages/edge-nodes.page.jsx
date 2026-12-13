/** 边缘节点页面模块。 */
import edgeNodeEntity from '../entities/edge-node.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={edgeNodeEntity} />;
    }
};
