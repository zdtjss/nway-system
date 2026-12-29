/**
 * wujie-vue3 卸载收尾修正（三方缺陷兜底，适配 wujie-vue3@2.1.1）。
 *
 * current.vue 为每个 wujie 应用分配独立承载容器（:key），切换页签会卸载旧 WujieVue
 * 组件实例。wujie-vue3@2.1.1 的收尾逻辑在此场景下有两个问题：
 *   1. beforeUnmount 立即从 window.__WUJIE_QUEUE 删除该应用名对应的启动队列。若应用
 *      首次 startApp 尚未完成，切回同一应用时新实例找不到队列，会绕过原有串行等待，
 *      与旧实例并发初始化同一个 sandbox；
 *   2. startApp 完成时若实例已卸载（isUnmounted），会调用 rawStartApp 返回的 destroy()
 *      销毁 sandbox。alive 模式下该 sandbox 已被同名新实例复用，销毁后页面白屏。
 *
 * 修正：
 *   1. beforeUnmount 保留 isUnmounted 标记与总线监听清理，但队列延迟到本实例启动链
 *      结束后、且仍未被新实例接管时才删除——启动中切回同名应用时新实例仍挂在同一队列
 *      尾部串行启动；无新实例接管时启动完成即清理，不产生泄漏；
 *   2. 重写 methods.startApp：alive 模式下启动完成不因卸载销毁 sandbox（切走只是隐藏，
 *      sandbox 留给同名新实例复用，真正关闭页签仍由 menuStore 的 destroyApp 销毁）；
 *      非 alive 模式保持上游“异步创建跨越卸载点则销毁孤儿 sandbox”的行为；
 *   3. startApp 失败（含卸载后容器脱离文档导致 active 阶段报错）时，清理尚未进入
 *      start（execFlag 未置位）的同名 sandbox，避免半初始化 sandbox 残留泄漏或污染下次打开。
 *
 * 做法：wujie-vue3 导出的是 defineComponent(选项对象)，Vue 3 对对象入参原样返回同一
 * 选项对象且未冻结，在首次渲染前替换 beforeUnmount 与 methods.startApp 即可生效。
 * 依赖升级后若这些字段不存在则跳过补丁，不影响启动。
 */
import WujieVue from 'wujie-vue3'
import { bus, startApp as rawStartApp } from 'wujie'
import type { startOptions } from 'wujie'

interface WujieVm {
    name?: string
    handleEmit?: (...args: unknown[]) => void
    startAppQueue?: Promise<unknown>
    isUnmounted?: boolean
    $props?: Record<string, unknown>
    $refs?: { wujie?: HTMLElement }
}

interface WujieVueOptions {
    beforeUnmount?: (this: WujieVm) => void
    methods?: {
        startApp?: (this: WujieVm) => Promise<unknown>
    }
    __nwayLifecycleFix?: boolean
}

interface WujieSandbox {
    execFlag?: boolean
    destroy?: () => Promise<void>
}

// 只作用于组件容器，不传给 startApp（与 wujie-vue3 内部 getStartOptions 保持一致）
const CONTAINER_PROPS = ['width', 'height', 'style']

function buildStartOptions(props: Record<string, unknown>): Record<string, unknown> {
    const options: Record<string, unknown> = {}
    Object.keys(props).forEach((key) => {
        if (!CONTAINER_PROPS.includes(key)) options[key] = props[key]
    })
    return options
}

/** 销毁指定应用名尚未完成启动（execFlag 未置位）的 sandbox；已开始执行脚本的 sandbox 不动 */
function destroyUnfinishedSandbox(name?: string): Promise<unknown> {
    try {
        if (!name) return Promise.resolve()
        const inject = (window as unknown as {
            __WUJIE_INJECT?: { idToSandboxMap?: Map<string, { wujie?: WujieSandbox }> }
        }).__WUJIE_INJECT
        const sandbox = inject?.idToSandboxMap?.get(name)?.wujie
        if (!sandbox || sandbox.execFlag || typeof sandbox.destroy !== 'function') return Promise.resolve()
        return Promise.resolve(sandbox.destroy()).catch((e) => {
            console.log(e)
        })
    } catch (e) {
        console.log(e)
        return Promise.resolve()
    }
}

const options = WujieVue as unknown as WujieVueOptions

if (!options.__nwayLifecycleFix && typeof options.beforeUnmount === 'function' && typeof options.methods?.startApp === 'function') {
    options.__nwayLifecycleFix = true

    options.beforeUnmount = function beforeUnmount(this: WujieVm) {
        this.isUnmounted = true
        // 注销全局总线监听：handleEmit 是组件实例上的方法，与本实例注册的是同一引用
        if (this.handleEmit) bus.$offAll(this.handleEmit)
        // 队列延迟清理：启动未结束时保留供同名新实例继续串行排队；
        // 本链结束（或被新实例接管）后仅在仍指向本实例链尾时删除，避免泄漏
        const name = this.name
        const queue = this.startAppQueue
        if (name && queue) {
            const cleanup = () => {
                const queueMap = (window as unknown as { __WUJIE_QUEUE?: Record<string, Promise<unknown>> }).__WUJIE_QUEUE
                if (queueMap && queueMap[name] === queue) delete queueMap[name]
            }
            queue.then(cleanup, cleanup)
        }
    }

    options.methods.startApp = function startApp(this: WujieVm): Promise<unknown> {
        if (this.isUnmounted) return Promise.resolve()
        const props = this.$props || {}
        const name = this.name
        let task: Promise<unknown>
        try {
            task = rawStartApp({
                ...buildStartOptions(props),
                el: this.$refs?.wujie
            } as unknown as startOptions)
        } catch (e) {
            console.log(e)
            return destroyUnfinishedSandbox(name)
        }
        return task
            .then((destroy) => {
                // alive：卸载只是切走页签，sandbox 保留给同名新实例复用，不能销毁；
                // 非 alive 保持上游的孤儿 sandbox 销毁行为
                if (this.isUnmounted && !props.alive && typeof destroy === 'function') {
                    destroy()
                }
            })
            .catch((e) => {
                console.log(e)
                // 启动失败，或卸载后容器已脱离文档导致 active 阶段报错：清理未完成启动的
                // 同名 sandbox，避免残留泄漏或污染下次打开（返回清理 Promise，启动队列会等待）
                return destroyUnfinishedSandbox(name)
            })
    }
}
