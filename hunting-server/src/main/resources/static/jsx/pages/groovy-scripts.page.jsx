/** Groovy 脚本页面模块。 */
import groovyScriptEntity from '../entities/groovy-script.jsx';
import EntityTable from '../table/EntityTable.jsx';

export default {
    render: function () {
        return <EntityTable entity={groovyScriptEntity} />;
    }
};
