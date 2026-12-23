import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import {
    AI_PANEL_DEFAULT_HEIGHT,
    AI_PANEL_MAX_HEIGHT,
    AI_PANEL_MAX_WIDTH,
    AI_PANEL_MIN_HEIGHT,
    AI_PANEL_MIN_WIDTH,
    AI_PANEL_WIDTH,
    AI_SIZE_KEY,
    GAP,
    ICON_SIZE,
    VIEWPORT_MARGIN
} from '@/components/global-search/constants'

const clamp = (value, min, max) => Math.min(Math.max(value, min), max)

// 面板与悬浮球的垂直对齐基准：悬浮球高度的一半（垂直中线）
const ANCHOR_MID = ICON_SIZE / 2

// 各缩放方向对应的全局光标，拖动过程中保持不变避免闪烁
const RESIZE_CURSORS = {
    n: 'ns-resize',
    s: 'ns-resize',
    e: 'ew-resize',
    w: 'ew-resize',
    ne: 'nesw-resize',
    nw: 'nwse-resize',
    se: 'nwse-resize',
    sw: 'nesw-resize'
}

/**
 * AI 面板相对悬浮图标的布局、拖动与缩放。
 * 展开方向跟随图标位置自动切换；面板尺寸由用户拖动缩放并持久化。
 */
export function useAiPanelLayout({ anchor, viewport }) {
    // 读取用户上次拖动后的尺寸，异常时回退默认值
    function readAiSize() {
        try {
            const saved = JSON.parse(localStorage.getItem(AI_SIZE_KEY) || 'null')
            if (saved && Number.isFinite(saved.width) && Number.isFinite(saved.height)) {
                return {
                    width: Math.min(Math.max(saved.width, AI_PANEL_MIN_WIDTH), AI_PANEL_MAX_WIDTH),
                    height: Math.min(Math.max(saved.height, AI_PANEL_MIN_HEIGHT), AI_PANEL_MAX_HEIGHT)
                }
            }
        } catch (e) {
            // localStorage 内容异常时回退默认尺寸
        }
        return { width: AI_PANEL_WIDTH, height: AI_PANEL_DEFAULT_HEIGHT }
    }

    const aiSize = ref(readAiSize())

    // 展开方向在面板打开期间保持稳定，避免拖动缩放时整个面板左右/上下跳动
    const aiPlacement = reactive({ horizontal: 'right', vertical: 'below' })

    function updateAiPlacement() {
        const vw = viewport.value.w
        const vh = viewport.value.h
        const width = Math.min(aiSize.value.width, Math.max(AI_PANEL_MIN_WIDTH, vw - VIEWPORT_MARGIN * 2))
        const rightSpace = vw - (anchor.value.left + ICON_SIZE + GAP) - VIEWPORT_MARGIN
        const leftSpace = anchor.value.left - GAP - VIEWPORT_MARGIN
        aiPlacement.horizontal = rightSpace >= width || rightSpace >= leftSpace ? 'right' : 'left'
        // 面板以悬浮球垂直中线为基准：优先从中线向下展开，下方放不下时改为底边对齐中线向上展开
        const belowSpace = vh - (anchor.value.top + ANCHOR_MID) - VIEWPORT_MARGIN
        const aboveSpace = anchor.value.top + ANCHOR_MID - VIEWPORT_MARGIN
        aiPlacement.vertical = belowSpace >= aiSize.value.height || belowSpace >= aboveSpace ? 'below' : 'above'
    }

    // 面板拖动偏移与拖动状态：偏移相对基准位置记录，面板跟随图标移动的同时保留用户摆放
    const aiOffset = ref({ left: 0, top: 0 })
    const aiDragging = ref(false)

    // AI 面板基准几何：以悬浮球垂直中线对齐并在其侧向展开，空间不足时自动换向，始终不超出视口
    const aiBaseLayout = computed(() => {
        const vw = viewport.value.w
        const vh = viewport.value.h
        const maxWidth = Math.max(AI_PANEL_MIN_WIDTH, vw - VIEWPORT_MARGIN * 2)
        const width = Math.min(aiSize.value.width, AI_PANEL_MAX_WIDTH, maxWidth)
        const toRight = aiPlacement.horizontal === 'right'
        // 面板相对 gs-root 绝对定位，left 需换算为相对图标的偏移，并把视口边界一并换算
        const offset = toRight ? ICON_SIZE + GAP : -GAP - width
        const minLeft = VIEWPORT_MARGIN - anchor.value.left
        const maxLeft = Math.max(minLeft, vw - width - VIEWPORT_MARGIN - anchor.value.left)
        const left = Math.min(Math.max(minLeft, offset), maxLeft)
        const below = aiPlacement.vertical === 'below'
        // 向下展开时顶边对齐悬浮球垂直中线，向上展开时底边对齐悬浮球垂直中线
        // 高度随拖动实时变化，受最大高度与视口高度限制，允许用户把面板拖高
        const maxHeight = Math.max(AI_PANEL_MIN_HEIGHT, vh - VIEWPORT_MARGIN * 2)
        const height = Math.min(aiSize.value.height, AI_PANEL_MAX_HEIGHT, maxHeight)
        const top = below ? ANCHOR_MID : ANCHOR_MID - height
        return { left, top, width, height, below }
    })

    // 面板最终位置：基准位置 + 用户拖动偏移，并限制在视口内
    const aiLayout = computed(() => {
        const { left, top, width, height, below } = aiBaseLayout.value
        const vw = viewport.value.w
        const vh = viewport.value.h
        const maxLeft = Math.max(VIEWPORT_MARGIN, vw - width - VIEWPORT_MARGIN)
        const maxTop = Math.max(VIEWPORT_MARGIN, vh - height - VIEWPORT_MARGIN)
        // 面板与悬浮球保持固定间距，并限制在视口内
        const viewLeft = Math.min(Math.max(VIEWPORT_MARGIN, anchor.value.left + left + aiOffset.value.left), maxLeft)
        const viewTop = Math.min(Math.max(VIEWPORT_MARGIN, anchor.value.top + top + aiOffset.value.top), maxTop)
        return {
            left: viewLeft - anchor.value.left,
            top: viewTop - anchor.value.top,
            width,
            height,
            below
        }
    })

    const aiPanelStyle = computed(() => {
        const { left, top, width, height } = aiLayout.value
        return {
            left: left + 'px',
            top: top + 'px',
            width: width + 'px',
            height: height + 'px'
        }
    })

    const aiHorizontal = computed(() => aiPlacement.horizontal)
    const aiVertical = computed(() => aiPlacement.vertical)

    let aiDragStart = null

    function onAiHeaderPointerDown(e) {
        if (e.button !== 0) return
        // 头部按钮不参与拖拽
        if (e.target.closest('button')) return
        e.preventDefault()
        aiDragStart = { x: e.clientX, y: e.clientY, left: aiOffset.value.left, top: aiOffset.value.top }
        aiDragging.value = true
        document.body.style.userSelect = 'none'
        window.addEventListener('pointermove', onAiHeaderPointerMove)
        window.addEventListener('pointerup', onAiHeaderPointerUp)
        window.addEventListener('pointercancel', onAiHeaderPointerUp)
    }

    function onAiHeaderPointerMove(e) {
        if (!aiDragStart) return
        aiOffset.value = {
            left: aiDragStart.left + (e.clientX - aiDragStart.x),
            top: aiDragStart.top + (e.clientY - aiDragStart.y)
        }
    }

    function onAiHeaderPointerUp() {
        window.removeEventListener('pointermove', onAiHeaderPointerMove)
        window.removeEventListener('pointerup', onAiHeaderPointerUp)
        window.removeEventListener('pointercancel', onAiHeaderPointerUp)
        document.body.style.userSelect = ''
        aiDragging.value = false
        if (!aiDragStart) return
        aiDragStart = null
        // 按视口范围收敛偏移，避免面板被拖出屏幕后拖不回来
        const base = aiBaseLayout.value
        const maxLeft = Math.max(VIEWPORT_MARGIN, viewport.value.w - base.width - VIEWPORT_MARGIN)
        const maxTop = Math.max(VIEWPORT_MARGIN, viewport.value.h - base.height - VIEWPORT_MARGIN)
        const viewLeft = Math.min(Math.max(VIEWPORT_MARGIN, anchor.value.left + base.left + aiOffset.value.left), maxLeft)
        const viewTop = Math.min(Math.max(VIEWPORT_MARGIN, anchor.value.top + base.top + aiOffset.value.top), maxTop)
        aiOffset.value = {
            left: viewLeft - (anchor.value.left + base.left),
            top: viewTop - (anchor.value.top + base.top)
        }
    }

    let aiResizeStart = null

    // dir 为拖动方向：n/s/e/w 对应四边，ne/nw/se/sw 对应四角
    function onAiResizeDown(e, dir) {
        if (e.button !== 0) return
        e.preventDefault()
        e.stopPropagation()
        const layout = aiLayout.value
        aiResizeStart = {
            x: e.clientX,
            y: e.clientY,
            // 以视口坐标记录起始矩形，便于四边与四角统一计算
            left: anchor.value.left + layout.left,
            top: anchor.value.top + layout.top,
            width: layout.width,
            height: layout.height,
            hDir: dir.includes('e') ? 1 : dir.includes('w') ? -1 : 0,
            vDir: dir.includes('s') ? 1 : dir.includes('n') ? -1 : 0
        }
        // 拖动过程中保持缩放光标，避免指针移出热区后光标闪烁
        document.body.style.cursor = RESIZE_CURSORS[dir] || ''
        document.body.style.userSelect = 'none'
        window.addEventListener('pointermove', onAiResizeMove)
        window.addEventListener('pointerup', onAiResizeUp)
        window.addEventListener('pointercancel', onAiResizeUp)
    }

    function onAiResizeMove(e) {
        const start = aiResizeStart
        if (!start) return
        const vw = viewport.value.w
        const vh = viewport.value.h
        let { left, top, width, height } = start

        // 水平：向右拖固定左边，向左拖固定右边，保证拖动边跟随指针、对边不动
        const moveX = e.clientX - start.x
        if (start.hDir === 1) {
            const maxWidth = Math.max(AI_PANEL_MIN_WIDTH, Math.min(AI_PANEL_MAX_WIDTH, vw - VIEWPORT_MARGIN - start.left))
            width = clamp(start.width + moveX, AI_PANEL_MIN_WIDTH, maxWidth)
        } else if (start.hDir === -1) {
            const right = start.left + start.width
            const minLeft = Math.max(VIEWPORT_MARGIN, right - AI_PANEL_MAX_WIDTH)
            const maxLeft = right - AI_PANEL_MIN_WIDTH
            left = clamp(start.left + moveX, minLeft, maxLeft)
            width = right - left
        }

        // 垂直：向下拖固定上边，向上拖固定下边
        const moveY = e.clientY - start.y
        if (start.vDir === 1) {
            const maxHeight = Math.max(AI_PANEL_MIN_HEIGHT, Math.min(AI_PANEL_MAX_HEIGHT, vh - VIEWPORT_MARGIN - start.top))
            height = clamp(start.height + moveY, AI_PANEL_MIN_HEIGHT, maxHeight)
        } else if (start.vDir === -1) {
            const bottom = start.top + start.height
            const minTop = Math.max(VIEWPORT_MARGIN, bottom - AI_PANEL_MAX_HEIGHT)
            const maxTop = bottom - AI_PANEL_MIN_HEIGHT
            top = clamp(start.top + moveY, minTop, maxTop)
            height = bottom - top
        }

        aiSize.value = { width, height }
        // 尺寸变化会改变基准位置，回写偏移量使面板停在目标矩形上
        const base = aiBaseLayout.value
        aiOffset.value = {
            left: left - anchor.value.left - base.left,
            top: top - anchor.value.top - base.top
        }
    }

    function onAiResizeUp() {
        window.removeEventListener('pointermove', onAiResizeMove)
        window.removeEventListener('pointerup', onAiResizeUp)
        window.removeEventListener('pointercancel', onAiResizeUp)
        document.body.style.cursor = ''
        document.body.style.userSelect = ''
        if (aiResizeStart) {
            try {
                localStorage.setItem(AI_SIZE_KEY, JSON.stringify(aiSize.value))
            } catch (e) {
                // 存储失败不影响本次缩放
            }
        }
        aiResizeStart = null
    }

    // 图标拖动、窗口缩放都会改变锚点，面板展开方向随之重算
    watch([anchor, viewport], updateAiPlacement)
    updateAiPlacement()

    onBeforeUnmount(() => {
        window.removeEventListener('pointermove', onAiHeaderPointerMove)
        window.removeEventListener('pointerup', onAiHeaderPointerUp)
        window.removeEventListener('pointercancel', onAiHeaderPointerUp)
        window.removeEventListener('pointermove', onAiResizeMove)
        window.removeEventListener('pointerup', onAiResizeUp)
        window.removeEventListener('pointercancel', onAiResizeUp)
        document.body.style.cursor = ''
        document.body.style.userSelect = ''
    })

    return {
        aiPanelStyle,
        aiHorizontal,
        aiVertical,
        headerDragging: aiDragging,
        onAiHeaderPointerDown,
        onAiResizeDown
    }
}
