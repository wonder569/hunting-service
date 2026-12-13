/** 渠道管理页面模块。 */
import channelEntity from '../entities/channel.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={channelEntity} />;
    }
};
