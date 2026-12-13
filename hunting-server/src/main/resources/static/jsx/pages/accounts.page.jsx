/** 账号管理页面模块。 */
import accountEntity from '../entities/account.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={accountEntity} />;
    }
};
