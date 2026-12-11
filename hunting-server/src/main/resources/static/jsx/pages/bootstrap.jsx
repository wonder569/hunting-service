/**
 * 页面启动器：每个管理页的 jsx 入口调用 bootstrapEntity(key)，
 * 由这里统一挂载 AdminLayout + EntityTable 到 #root。
 */
import { ENTITIES } from '../entities/index.js';
import AdminLayout from '../layout/AdminLayout.jsx';
import EntityTable from '../table/EntityTable.jsx';

export function bootstrapEntity(entityKey) {
    const entity = ENTITIES[entityKey];
    if (!entity) {
        document.getElementById('root').innerHTML = '未知实体：' + entityKey;
        return;
    }
    ReactDOM.createRoot(document.getElementById('root')).render(
        <AdminLayout>
            <EntityTable entity={entity} />
        </AdminLayout>
    );
}

/** 通用挂载（仪表盘等非实体页面使用）。 */
export function bootstrapRender(element) {
    ReactDOM.createRoot(document.getElementById('root')).render(
        <AdminLayout>{element}</AdminLayout>
    );
}
