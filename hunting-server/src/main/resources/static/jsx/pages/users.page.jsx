/** 用户管理页面模块。 */
import userEntity from '../entities/user.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={userEntity} />;
    }
};
