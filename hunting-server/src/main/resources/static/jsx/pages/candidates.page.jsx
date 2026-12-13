/** 候选人页面模块。 */
import candidateEntity from '../entities/candidate.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={candidateEntity} />;
    }
};
