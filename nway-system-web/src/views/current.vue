<template>
    <div id="currentMainApp" v-if="!!currentApp && !!currentApp.host && currentApp.renderType !== 'iFrame'">

        <micro-app v-if="renderTypePrefix === 'microApp'" :iframe="currentApp.renderType.indexOf('-iframe') > 0"
            :name="currentApp.name" :url="currentApp.host" :default-page="currentApp.defaultPage" keep-alive keep-router-state
            @error="onMicroAppError"
            @mounted="onMicroAppReady"
            @aftershow="onMicroAppReady"></micro-app>

        <!-- key：每个 wujie 实例独占承载容器。wujie destroy 会清空 sandbox.el（即组件根 div），
             复用同一组件实例时关闭后台 wujie 页签会误清当前页签 DOM；即使 wujie 后续修复也无副作用 -->
        <WujieVue v-if="renderTypePrefix === 'wujie'" :key="currentApp.name + '|' + currentApp.renderType" :name="currentApp.name" :url="currentApp.host"
            :degrade="currentApp.renderType.indexOf('-iframe') > 0" alive :sync="true"
            :props="wujieProps"
            :plugins="wujiePlugins"
            :degrade-attrs="wujieDegradeAttrs"
            :loadError="onWujieLoadError"
            :afterMount="onWujieReady"
            :activated="onWujieActivated"></WujieVue>
    </div>
    <div id="currentMainIframe" v-show="!!currentApp && !!currentApp.host && currentApp.renderType === 'iFrame'">
    </div>
    <div id="currentMainComp" v-show="!!currentComp">
        <KeepAlive :include="keepAliveInclude">
            <component v-if="currentComp" :is="currentComp" :key="currentComp"></component>
        </KeepAlive>
    </div>
    <!-- 默认兜底页：无匹配页面时展示欢迎页 -->
    <SystemHomeWelcomePage v-if="(!currentApp || !currentApp.host) && !currentComp" />
    <!-- 子应用等待遮罩：micro-app / wujie / iframe 首载或实例重建期间避免空白页。
         fixed 定位但 z-index 低于工具栏，加载中仍可切换/关闭页签 -->
    <div v-if="showSubAppLoading" class="subapp-loading-mask">
        <PageLoading />
    </div>
</template>

<script setup>
import { onMounted, onUnmounted, watch, computed, ref } from 'vue'
import { storeToRefs } from 'pinia'
import { useCurrentPageStore } from '@/stores/menuStore'
import { useIframeAppStore } from '@/stores/iframeAppStore'
import auth from '@/js/auth.js'
import microApp from '@micro-zoe/micro-app'
import { bus } from 'wujie'
import { ElMessage } from 'element-plus'
import { RENDERER_CAPS } from '@/microfront/capabilities'
import { notifyPageActivated } from '@/js/subAppBridge'
import PageLoading from '@/components/PageLoading.vue'

const currentPageStore = useCurrentPageStore()
const { currentApp, currentComp, currentUrl, showIndex, pageList, favorite } = storeToRefs(currentPageStore)

const iframeAppStore = useIframeAppStore()

const renderTypePrefix = computed(() => currentApp.value.renderType ? currentApp.value.renderType.split('-')[0] : '')

// 本地组件 keep-alive 缓存名单：仅缓存仍处于打开状态的页签组件。
// 关闭页签后其文件名从名单移除，缓存实例被真正销毁，再次打开时重新挂载并重新执行数据接口；
// 未关闭的页签切换仍走缓存（onActivated），保持原有交互。
// 注意：include 匹配的是异步组件解析后的 __name（SFC 文件名），故取 url 最后一段。
const keepAliveInclude = computed(() => {
    const names = new Set()
    const collect = (url) => {
        if (!url || url.startsWith('http://') || url.startsWith('https://')) return
        let base = url.indexOf('?') !== -1 ? url.substring(0, url.indexOf('?')) : url
        if (base.endsWith('.vue')) base = base.substring(0, base.length - 4)
        const name = base.substring(base.lastIndexOf('/') + 1)
        if (name) names.add(name)
    }
    pageList.value.forEach((m) => collect(m.url))
    // 首页无关闭入口，始终保留缓存，避免每次返回首页都重新加载
    collect(favorite.value?.index?.url)
    // “所有菜单”页：不依赖页签插入结果，始终保留缓存（其 onActivated 负责加载数据）
    collect(currentPageStore.userMenuFull.url)
    // 当前显示页面始终保留缓存，防止关闭切换瞬间被误销毁
    collect(currentUrl.value)
    return Array.from(names)
})

// 菜单归属租户作为工作租户下发：空值与公共共享租户 public 不具备业务租户语义（手工菜单可能记应用租户 public），
// 一律视为"不下发"，由子应用清空工作租户，避免把 public 当工作租户导致 403。
function workTenantCodeOf(app) {
    const code = (app && app.tenantCode) || ""
    return code && code !== 'public' ? code : ""
}

// 构造下发给子应用的鉴权数据。withWorkTenant=false 仅用于 token 续期：只推 token+user，不触碰工作租户，
// 避免续期覆盖其它实例的工作租户。
function buildAuthData(app, withWorkTenant = true) {
    const data = { token: auth.getToken(), user: auth.getUser() }
    if (withWorkTenant) data.workTenantCode = workTenantCodeOf(app)
    return data
}

// micro-app 鉴权数据统一由 syncAuthToSubApps 显式 setData 推送，不再使用 :data 属性绑定：
// 复用 <micro-app> 元素切换 A→B 时，Vue 先改 name/url（micro-app 延迟处理，appName 仍是 A），
// 后写 data 属性会把 B 的租户/用户误推给 A；显式推送无此顺序依赖。

// wujie 初始 props：仅注入一次（非响应式），运行时变更由 syncAuthToSubApps 按实例名定向推送。
// appName 供子应用订阅"属于自己的"实例事件——alive 下多实例并存，全局广播会把租户串给其它存活实例。
const wujieProps = computed(() => ({
    ...buildAuthData(currentApp.value),
    appName: currentApp.value?.name || ""
}))

// wujie 首帧基础样式：子应用自身 CSS 加载前，shadow 内 <body> 带浏览器默认 8px 外边距，
// 承载容器定高 100% 时会让宿主内容区短暂出现滚动条（打开应用页面时一闪而过）。
const wujiePlugins = [
    {
        cssBeforeLoaders: [{ content: 'html, body { margin: 0; }' }]
    }
]

// wujie 降级 iframe 首帧样式：iframe 默认带边框且为行内元素，会撑出宿主内容区滚动条；
// 铺满已定高的承载容器，并消除默认边框与基线间隙
const wujieDegradeAttrs = {
    style: 'width: 100%; height: 100%; border: 0; display: block;'
}

// 加载守卫：多渲染器门户的主要排障手段——超时未就绪时给出可操作提示，而不是只留一句"请稍后重试"。
// 就绪时机：micro-app 的 mounted/aftershow（首载与保活重显）、wujie 的 afterMount/activated。
const LOAD_TIMEOUT = 10000
// 等待遮罩延迟：保活实例切换（aftershow/activated）几乎同步完成，延迟显示避免遮罩一闪而过；
// 只有真正进入慢加载时才出现等待效果
const LOADING_SHOW_DELAY = 150
let loadTimer = null
let loadingTimer = null
let subAppReady = false
// 当前正在等待就绪的实例标识：用于识别「同一实例仍在首载时被重复打开」
let waitIdentity = ''
// micro-app / wujie 子应用首载或实例重建期间的内容区等待遮罩
const subAppLoading = ref(false)

/**
 * 子应用实例标识。
 * 同一 url 跨租户切换会复用同一 wujie/micro-app 实例（不触发生命周期钩子），
 * 据此区分「实例已在展示」与「实例需要首载」，避免误显示遮罩与误报超时。
 */
function appIdentity(app) {
    return app && app.host ? `${app.renderType || ''}|${app.name || ''}|${app.host}` : ''
}

/** 就绪/激活回调是否属于当前展示的应用：快速切换页签时，旧实例的迟到回调不能关闭新实例的遮罩 */
function isCurrentAppName(name) {
    return !name || !currentApp.value || name === currentApp.value.name
}

// 纯 iFrame 没有就绪回调，等待状态由 iframeAppStore 的 load 状态驱动（打开时登记、load 后移除）
const iframeLoading = computed(() => {
    const app = currentApp.value
    return !!(app && app.renderType === 'iFrame' && app.host && iframeAppStore.loadingHosts.includes(app.host))
})

const showSubAppLoading = computed(() => subAppLoading.value || iframeLoading.value)

// 提示中使用菜单名称而非技术地址：用户对 host / 渲染类型无感，排障信息只写控制台
function currentMenuName() {
    const app = currentApp.value
    if (!app) return '页面'
    const menu = pageList.value.find(m => m.url === app.url || m.url === currentUrl.value)
    return (menu && menu.name) || '该页面'
}

// 按渲染器能力给出面向使用者的处置建议（能力表见 src/microfront/capabilities.ts）：
// 只说明可以怎么做，提示文案中不出现 X-Frame-Options / CSP / CORS 等技术名词
function rendererHint() {
    const cap = RENDERER_CAPS[currentApp.value?.renderType]
    if (!cap) return '请稍后重试，若持续失败请联系管理员'
    return cap.embedableWhenFrameDenied
        ? '请稍后重试，若持续失败请联系管理员检查该应用的访问配置'
        : '该应用可能不允许在当前系统中打开，请联系管理员调整该菜单的打开方式'
}

// 同一时刻只保留一条加载异常提示：超时提示展示期间应用最终加载失败时，
// 先关闭超时提示再展示失败提示（失败信息更明确），避免同一故障叠加两条提示。
// 两类提示的内容都保留，各自场景仍会使用，不做删减。
let activeLoadIssue = null

function notifyLoadIssue(message, type) {
    const identity = appIdentity(currentApp.value)
    if (activeLoadIssue) {
        // 同一实例的同类提示正在展示，不重复弹
        if (activeLoadIssue.identity === identity && activeLoadIssue.type === type) return
        activeLoadIssue.close()
    }
    let handle = null
    handle = ElMessage({
        message,
        type,
        showClose: true,
        duration: type === 'warning' ? 30000 : 10000,
        onClose: () => {
            // 只有仍是本次提示时才清空，避免迟到的关闭回调误清新提示
            if (activeLoadIssue && activeLoadIssue.close === handle) activeLoadIssue = null
        }
    })
    activeLoadIssue = { identity, type, close: handle }
}

function armLoadGuard(alreadyMounted = false) {
    const identity = appIdentity(currentApp.value)
    // 同一实例仍在首载中（如慢加载期间重复点击同一菜单）：保持现有等待状态，
    // 不能重置计时/遮罩，否则会提前撤掉等待效果并丢失超时提示
    if (identity && identity === waitIdentity && !subAppReady) return
    clearTimeout(loadTimer)
    clearTimeout(loadingTimer)
    subAppLoading.value = false
    subAppReady = false
    waitIdentity = identity
    const prefix = currentApp.value?.renderType ? currentApp.value.renderType.split('-')[0] : ''
    // 纯 iFrame 通道没有就绪回调，不参与守卫（避免误报）；native 本地页无 host，也不参与
    if (prefix !== 'microApp' && prefix !== 'wujie') {
        subAppReady = true
        return
    }
    // 同一实例复用（如相同 url 跨租户切换）：实例已处于展示状态，不存在首载白屏，
    // 也不会再触发生命周期钩子，计时会误显示遮罩并误报超时
    if (alreadyMounted) {
        subAppReady = true
        return
    }
    // 延迟显示等待遮罩：就绪事件先到则遮罩始终不出现，避免快速切换时闪烁
    loadingTimer = setTimeout(() => {
        if (!subAppReady) subAppLoading.value = true
    }, LOADING_SHOW_DELAY)
    loadTimer = setTimeout(() => {
        if (subAppReady) return
        notifyLoadIssue(`「${currentMenuName()}」加载超时（${LOAD_TIMEOUT / 1000} 秒）：${rendererHint()}`, 'warning')
    }, LOAD_TIMEOUT)
}

/** 结束等待状态（就绪或加载失败） */
function stopSubAppLoading() {
    subAppReady = true
    waitIdentity = ''
    clearTimeout(loadTimer)
    clearTimeout(loadingTimer)
    subAppLoading.value = false
}

function onSubAppReady() {
    stopSubAppLoading()
    syncAuthToSubApps()
    // 页签重新显示后通知该子应用：保活实例在隐藏期间会被清空数据/事件监听，
    // 必须在 aftershow / activated 之后发送，来源页签（如流程待办列表）才能收到并刷新
    if (currentApp.value && currentApp.value.host && !showIndex.value) {
        notifyPageActivated(currentApp.value)
    }
}

// micro-app 就绪（首载 mounted / 保活重显 aftershow），事件 detail 携带应用名
function onMicroAppReady(e) {
    const name = e && e.detail && e.detail.name
    if (!isCurrentAppName(name)) return
    onSubAppReady()
}

// wujie 就绪（首载 afterMount / 保活重显 activated）：子应用 iframe 的 window.__WUJIE.id 即实例名
function wujieAppName(appWindow) {
    return (appWindow && appWindow.__WUJIE && appWindow.__WUJIE.id) || ''
}

function onWujieReady(appWindow) {
    if (!isCurrentAppName(wujieAppName(appWindow))) return
    onSubAppReady()
}

// ===== 子应用打印修复 =====
/**
 * micro-app（iframe 沙箱）与 wujie 的子应用 JS 运行在 display:none 的空白沙箱 iframe 中：
 * micro-app 沙箱文档是 iframeSrc（empty.html），wujie 沙箱以 srcdoc 空白文档启动。
 * 子应用调用 window.print() 时打印的是这个空白文档，打印预览即为空白页。
 *
 * 子应用真实内容渲染在宿主文档（micro-app / wujie，微前端注入 DOM）或独立的渲染 iframe
 * （wujie 降级）中，因此在沙箱窗口上接管 print：
 *  - micro-app / wujie：打印宿主文档（配合 base.css 的 @media print 只输出当前页面）；
 *  - wujie 降级：打印 data-wujie-id 对应的真实渲染 iframe 自身（内容与样式都在其中）。
 * 纯 iFrame 子应用运行在自己的真实 iframe 里，window.print() 打印自身内容，无需处理。
 *
 * 沙箱 iframe 由框架动态创建，且 wujie 的 afterMount 只有子应用改造了 __WUJIE_MOUNT 才会触发，
 * 故不依赖生命周期回调，统一在 DOM 插入时接管（并在每次 load 后重打，导航会重建 window）。
 */
let sandboxPrintObserver = null

function installSandboxPrintPatch() {
    if (sandboxPrintObserver || typeof MutationObserver === 'undefined') return
    sandboxPrintObserver = new MutationObserver((records) => {
        records.forEach((record) => {
            record.addedNodes.forEach((node) => {
                if (node && node.nodeName === 'IFRAME') bindSandboxPrint(node)
            })
        })
    })
    sandboxPrintObserver.observe(document.body, { childList: true, subtree: true })
    // 首屏恢复页签时，沙箱可能在监听安装前就已创建
    document.querySelectorAll('iframe').forEach(bindSandboxPrint)
}

function bindSandboxPrint(frame) {
    const isMicroSandbox = frame.getAttribute('powered-by') === 'micro-app'
    const isWujieSandbox = !isMicroSandbox && frame.hasAttribute('data-wujie-flag')
    if (!isMicroSandbox && !isWujieSandbox) return
    // 每个 iframe 只绑定一次 load：后续导航（load）会重建 window，需重新接管
    if (!frame.__nwayPrintBound) {
        frame.__nwayPrintBound = true
        frame.addEventListener('load', () => patchSandboxWindow(frame))
    }
    patchSandboxWindow(frame)
}

function patchSandboxWindow(frame) {
    const sandboxWindow = frame && frame.contentWindow
    if (!sandboxWindow) return
    if (frame.getAttribute('powered-by') === 'micro-app') {
        setSandboxPrint(sandboxWindow, () => window.print())
        return
    }
    const appName = frame.name
    setSandboxPrint(sandboxWindow, () => {
        // 降级模式的渲染 iframe 会随路由刷新重建，调用时再查找
        const renderFrame = appName
            ? document.querySelector(`iframe[data-wujie-id="${cssEscape(appName)}"]`)
            : null
        if (renderFrame && renderFrame.contentWindow) {
            renderFrame.contentWindow.print()
        } else {
            window.print()
        }
    })
}

function cssEscape(value) {
    return typeof CSS !== 'undefined' && CSS.escape ? CSS.escape(value) : value
}

function setSandboxPrint(sandboxWindow, handler) {
    try {
        sandboxWindow.print = handler
    } catch (e) {
        console.warn('[print] 接管子应用打印失败:', e)
    }
}

// micro-app 加载失败兜底：给出用户提示并结束等待，避免白屏无反馈
function onMicroAppError(e) {
    // 旧实例（页签已切换）的失败回调不影响当前实例
    if (!isCurrentAppName(e && e.detail && e.detail.name)) return
    stopSubAppLoading()
    console.error('[micro-app] 应用加载失败:', currentApp.value.name, currentApp.value.host, rendererHint(), e)
    notifyLoadIssue(`「${currentMenuName()}」加载失败：${rendererHint()}`, 'error')
}

// wujie 加载失败兜底
function onWujieLoadError(url, e) {
    // 旧实例（页签已切换）的失败回调不影响当前实例
    if (url && currentApp.value?.host && url !== currentApp.value.host) return
    stopSubAppLoading()
    console.error('[wujie] 应用加载失败:', currentApp.value?.name, url, rendererHint(), e)
    notifyLoadIssue(`「${currentMenuName()}」加载失败：${rendererHint()}`, 'error')
}

// wujie alive 模式重新激活回调（degrade 降级 iframe 需重新校正尺寸）
function onWujieActivated(appWindow) {
    // 旧实例的迟到回调不影响当前页签的遮罩/守卫状态
    if (!isCurrentAppName(wujieAppName(appWindow))) return
    // 重新激活即视为就绪（清除加载守卫计时器，并向当前实例重推最新鉴权信息）
    onSubAppReady()
    const wujieInstance = appWindow && appWindow.__WUJIE
    if (wujieInstance && wujieInstance.degrade) {
        adjustWujieIframe(wujieInstance.id)
    }
}

// 鉴权信息变更时，向子应用实时同步（token 滑动续期后子应用仍持有旧 token）
let stopAuthSync = null
// 登出时通知子应用清空自己的登录态（与宿主同源共享存储的 wujie 实例由 clearUser 直接清理）
let stopLogoutSync = null

/**
 * 向所有存活的 micro-app 实例投递数据（含 keep-alive 隐藏的后台页签）。
 * 当前应用可能尚未完成注册（加载中），一并按 name 写入事件中心缓存。
 */
function syncAllMicroApps(data) {
    const names = new Set(microApp.getAllApps())
    const app = currentApp.value
    if (app && app.name && app.renderType && app.renderType.startsWith('microApp')) {
        names.add(app.name)
    }
    names.forEach((name) => microApp.setData(name, data))
}

/** 是否存在存活的 wujie 实例（含 alive 隐藏的后台页签），避免无实例时全局广播告警 */
function hasAliveWujieApp() {
    try {
        const cache = window.__WUJIE_INJECT && window.__WUJIE_INJECT.idToSandboxMap
        if (!cache || typeof cache.values !== 'function') return false
        for (const entry of cache.values()) {
            if (entry && entry.wujie) return true
        }
    } catch (e) {
        // 忽略：wujie 内部结构变化时退化为不广播全局事件
    }
    return false
}

function syncAuthToSubApps(withWorkTenant = true) {
    const app = currentApp.value
    const prefix = app && app.renderType ? app.renderType.split('-')[0] : ''
    const hasCurrentSubApp = !!(app && app.host && app.renderType)

    if (withWorkTenant) {
        // 携带工作租户的同步只发给当前实例，避免串改其它存活实例的租户
        if (!hasCurrentSubApp) return
        const data = buildAuthData(app, true)
        if (prefix === 'microApp') {
            microApp.setData(app.name, data)
        } else if (prefix === 'wujie') {
            bus.$emit('nway:auth-change:' + app.name, data)
        }
        return
    }

    // token 续期只推 token+user（不含工作租户）：覆盖所有存活实例（含后台保活页签）
    const data = buildAuthData(app, false)
    syncAllMicroApps(data)
    if (prefix === 'wujie') {
        bus.$emit('nway:auth-change:' + app.name, data)
    }
    // 兼容按文档订阅 'nway:auth-change' 的 wujie 子应用，且不会串改其它存活实例的租户
    if (prefix === 'wujie' || hasAliveWujieApp()) bus.$emit('nway:auth-change', data)
}

/**
 * 登出广播：token 已清空，显式告知所有存活子应用移除自身登录态。
 * micro-app 逐个实例投递；wujie 定向 + 全局广播覆盖所有存活实例。
 */
function broadcastLogout() {
    const payload = { token: '', user: null, logout: true }
    syncAllMicroApps(payload)
    const app = currentApp.value
    const isWujieCurrent = !!(app && app.host && app.renderType && app.renderType.split('-')[0] === 'wujie')
    if (isWujieCurrent) {
        bus.$emit('nway:auth-change:' + app.name, payload)
    }
    if (isWujieCurrent || hasAliveWujieApp()) bus.$emit('nway:auth-change', payload)
}

onMounted(() => {
    // token 续期只推 token+user，不携带工作租户
    stopAuthSync = auth.onTokenChange(() => syncAuthToSubApps(false))
    // 登出/登录失效：告知子应用移除自身 token（同源实例的存储已由 auth.clearUser 清理）
    stopLogoutSync = auth.onLogout(() => broadcastLogout())
    // 首屏/刷新恢复：显式推送一次鉴权数据（替代原 :data 属性绑定，早于子应用启动写入事件中心）
    syncAuthToSubApps()
    // 子应用沙箱 window.print 接管（打印空白页修复）
    installSandboxPrintPatch()
    // 首屏已恢复页签时，同样需要计时（否则刷新后直接白屏不会提示）
    armLoadGuard()
    if (currentApp.value && currentApp.value.renderType === 'iFrame') {
        iframeAppStore.open(currentApp.value)
    }
})

onUnmounted(() => {
    clearTimeout(loadTimer)
    clearTimeout(loadingTimer)
    if (sandboxPrintObserver) {
        sandboxPrintObserver.disconnect()
        sandboxPrintObserver = null
    }
    if (stopAuthSync) {
        stopAuthSync()
        stopAuthSync = null
    }
    if (stopLogoutSync) {
        stopLogoutSync()
        stopLogoutSync = null
    }
})

watch(() => currentApp.value, (newApp, oldApp) => {
    if (newApp && newApp.renderType === 'iFrame') {
        iframeAppStore.open(newApp)
    }
    // 渲染目标变化即重新计时：新目标未就绪时给出等待效果，超时给出可操作提示。
    // 同一实例（如相同 url 跨租户切换）已在展示，不会再触发生命周期钩子，无需等待。
    armLoadGuard(!!appIdentity(newApp) && appIdentity(newApp) === appIdentity(oldApp))
    // 菜单切换时向当前子应用按实例重推：同 url 跨租户会复用同一个 wujie 实例（不触发 activated），
    // 只有此处能刷新其工作租户；切到非子应用页面（native/iFrame）时无接收方，各存活实例保留自身租户，
    // 不做跨实例清空（各实例租户本就应各自独立，强行清空会使其后台请求落到错误租户）。
    syncAuthToSubApps()
})

function adjustWujieIframe(wujieId) {
    const iframe = document.querySelector(`iframe[data-wujie-id="${cssEscape(wujieId)}"]`);
    if (iframe) {
        // 铺满已定高的承载容器（内容区已按 8px 间距/工具栏避让定尺寸），
        // 不能用视口尺寸，否则会超出内容区导致宿主出现横竖滚动条
        iframe.style.cssText = "width: 100%; height: 100%; border: 0; display: block;";
    } else {
        console.log('未找到指定的 wujie iframe');
    }
}

</script>

<style scoped lang="scss">
/* 子应用等待遮罩：铺满内容区；z-index 低于工具栏(99999999)与全局弹层，
   加载期间仍可切换/关闭页签，不遮挡宿主交互入口 */
.subapp-loading-mask {
    position: fixed;
    inset: 0;
    z-index: 100;
}
</style>

