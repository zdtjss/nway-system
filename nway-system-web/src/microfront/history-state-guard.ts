/**
 * 宿主 history.state 保护（wujie 路由同步补丁）。
 *
 * wujie 在 syncUrlToWindow / clearInactiveAppUrl / pushUrlToWindow 中以
 * history.replaceState(null, '', url) / pushState(null, '', url) 写地址栏，
 * 会把宿主 Vue Router 与 micro-app（router-mode=state）写入的 history.state 清空。
 *
 * 这里只做一层薄包装：调用方传入 null/undefined 时沿用当前 history.state，
 * 其它调用（Vue Router / micro-app 传入对象）原样透传。
 *
 * 用访问器挂在 history 实例上而不是一次性替换函数：micro-app 在沙箱启停时会
 * 重新给 history.replaceState / pushState 赋值（patchHistory / releasePatchHistory），
 * 访问器可保证包装始终在最外层；wujie 后续自行修复（不再传 null）时也不会冲突。
 *
 * 注意：必须在 microApp.start() 之后安装，确保 micro-app 在 initGlobalEnv 中捕获的是
 * 原生 history 方法，避免与其 history 补丁相互包裹造成递归调用。
 */
const GUARD_FLAG = '__nwayHistoryStateGuard__'

type HistoryMethod = 'pushState' | 'replaceState'

export function installHistoryStateGuard(): void {
    const history = window.history as History & { [GUARD_FLAG]?: boolean }
    if (history[GUARD_FLAG]) return
    history[GUARD_FLAG] = true

    const install = (method: HistoryMethod) => {
        let target: History[HistoryMethod] = history[method]
        const wrapped = function (this: History, data: unknown, unused: string, url?: string | URL | null) {
            if (data === null || data === undefined) {
                const current = history.state
                if (current !== null && current !== undefined) data = current
            }
            return target.call(this, data, unused, url)
        }
        Object.defineProperty(history, method, {
            configurable: true,
            get() {
                return wrapped
            },
            set(fn: History[HistoryMethod]) {
                if (typeof fn === 'function') target = fn
            },
        })
    }

    install('replaceState')
    install('pushState')
}
