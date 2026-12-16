import { createApp, h, ref } from 'vue'
import { ElConfigProvider } from 'element-plus'
import 'element-plus/dist/index.css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'dayjs/locale/zh-cn'
import { router } from "./router"
import { RouterView } from 'vue-router'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import "./style.css";

const locale = ref(zhCn)
window.addEventListener('auth:expired', () => {
    if (router.currentRoute.value.name !== 'login') {
        void router.replace({ name: 'login', query: { expired: '1' } })
    }
})

// 创建一个带有 render 函数的组件对象
const App = {
    render() {
        return h(ElConfigProvider, { locale: locale.value, size: 'small' }, {
            default: () => h(RouterView)
        })
    }
}
createApp(App)
.use(ElementPlus)
.use(router).mount('#app')
