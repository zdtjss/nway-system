<template>
    <div class="rich-editor" :class="{ 'is-disabled': disabled }">
        <div class="rich-toolbar">
            <button type="button" title="正文" @mousedown.prevent @click="exec('formatBlock', '<p>')">正文</button>
            <button type="button" title="三级标题" @mousedown.prevent @click="exec('formatBlock', '<h3>')">H3</button>
            <span class="rich-sep" />
            <button type="button" title="加粗" @mousedown.prevent @click="exec('bold')"><b>B</b></button>
            <button type="button" title="斜体" @mousedown.prevent @click="exec('italic')"><i>I</i></button>
            <button type="button" title="下划线" @mousedown.prevent @click="exec('underline')"><u>U</u></button>
            <button type="button" title="删除线" @mousedown.prevent @click="exec('strikeThrough')"><s>S</s></button>
            <span class="rich-sep" />
            <button type="button" title="无序列表" @mousedown.prevent @click="exec('insertUnorderedList')">• 列表</button>
            <button type="button" title="有序列表" @mousedown.prevent @click="exec('insertOrderedList')">1. 列表</button>
            <span class="rich-sep" />
            <button type="button" title="左对齐" @mousedown.prevent @click="exec('justifyLeft')">左</button>
            <button type="button" title="居中" @mousedown.prevent @click="exec('justifyCenter')">中</button>
            <button type="button" title="右对齐" @mousedown.prevent @click="exec('justifyRight')">右</button>
            <span class="rich-sep" />
            <button type="button" title="插入链接" @mousedown.prevent @click="insertLink">链接</button>
            <button type="button" title="清除格式" @mousedown.prevent @click="exec('removeFormat')">清格式</button>
            <button type="button" title="撤销" @mousedown.prevent @click="exec('undo')">撤销</button>
            <button type="button" title="重做" @mousedown.prevent @click="exec('redo')">重做</button>
        </div>
        <div
            ref="editorRef"
            class="rich-content"
            :contenteditable="disabled ? 'false' : 'true'"
            :data-placeholder="placeholder"
            @input="onInput"
            @blur="onBlur"
        />
    </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import DOMPurify from 'dompurify'

const props = withDefaults(defineProps<{
    modelValue?: string
    placeholder?: string
    disabled?: boolean
}>(), {
    modelValue: '',
    placeholder: '请输入内容',
    disabled: false
})

const emit = defineEmits<{
    (e: 'update:modelValue', value: string): void
}>()

const ALLOWED_TAGS = [
    'p', 'br', 'div', 'span', 'strong', 'b', 'em', 'i', 'u', 's', 'del',
    'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'ul', 'ol', 'li', 'blockquote', 'code', 'pre', 'hr', 'a'
]
const ALLOWED_ATTR = ['href', 'title', 'target', 'style']

const editorRef = ref<HTMLDivElement | null>(null)

function sanitize(html: string): string {
    return DOMPurify.sanitize(html || '', { ALLOWED_TAGS, ALLOWED_ATTR })
}

function normalizeHtml(html: string): string {
    const safe = sanitize(html)
    const text = safe
        .replace(/<br\s*\/?>/gi, '')
        .replace(/&nbsp;/gi, ' ')
        .replace(/<[^>]+>/g, '')
        .trim()
    return text ? safe : ''
}

function onInput() {
    const el = editorRef.value
    if (!el) return
    const html = normalizeHtml(el.innerHTML || '')
    if (!html && el.innerHTML) {
        el.innerHTML = ''
    }
    emit('update:modelValue', html)
}

function onBlur() {
    // 失焦时用清洗后的内容回写编辑器，保证编辑区与模型一致
    const el = editorRef.value
    if (!el) return
    const html = normalizeHtml(el.innerHTML)
    if (el.innerHTML !== html) {
        el.innerHTML = html
    }
    onInput()
}

watch(() => props.modelValue, (val) => {
    const el = editorRef.value
    if (!el) return
    const next = val || ''
    if (el.innerHTML === next) return
    if (document.activeElement === el && normalizeHtml(el.innerHTML) === normalizeHtml(next)) {
        return
    }
    el.innerHTML = next
})

onMounted(() => {
    if (editorRef.value) {
        editorRef.value.innerHTML = sanitize(props.modelValue || '')
    }
})

function exec(command: string, value?: string) {
    if (props.disabled) return
    editorRef.value?.focus()
    document.execCommand(command, false, value)
    onInput()
}

async function insertLink() {
    if (props.disabled) return
    const selection = window.getSelection()
    const savedRange = selection && selection.rangeCount > 0 ? selection.getRangeAt(0).cloneRange() : null
    try {
        const { value } = await ElMessageBox.prompt('请输入链接地址（http/https）', '插入链接', {
            inputPattern: /^https?:\/\/.+/i,
            inputErrorMessage: '请输入合法的 http/https 链接',
            confirmButtonText: '确定',
            cancelButtonText: '取消'
        })
        editorRef.value?.focus()
        if (savedRange) {
            const current = window.getSelection()
            current?.removeAllRanges()
            current?.addRange(savedRange)
        }
        if (!savedRange || savedRange.collapsed) {
            const safeUrl = escapeAttr(value)
            document.execCommand('insertHTML', false,
                `<a href="${safeUrl}" target="_blank">${escapeHtml(value)}</a>`)
        } else {
            document.execCommand('createLink', false, value)
            editorRef.value?.querySelectorAll('a').forEach((a) => {
                a.setAttribute('target', '_blank')
            })
        }
        onInput()
    } catch {
        // 取消输入
    }
}

function escapeAttr(value: string): string {
    return value.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
}

function escapeHtml(value: string): string {
    return escapeAttr(value)
}
</script>

<style scoped>
.rich-editor {
    width: 100%;
    border: 1px solid #dcdfe6;
    border-radius: 4px;
    overflow: hidden;
    background: #fff;
}
.rich-editor:focus-within {
    border-color: #409eff;
}
.rich-editor.is-disabled {
    background: #f5f7fa;
    opacity: 0.85;
}
.rich-toolbar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 4px;
    padding: 6px 8px;
    border-bottom: 1px solid #ebeef5;
    background: #fafafa;
}
.rich-toolbar button {
    border: 1px solid transparent;
    background: transparent;
    color: #606266;
    font-size: 12px;
    line-height: 20px;
    padding: 2px 6px;
    border-radius: 3px;
    cursor: pointer;
}
.rich-toolbar button:hover {
    background: #ecf5ff;
    border-color: #c6e2ff;
    color: #409eff;
}
.rich-sep {
    width: 1px;
    height: 14px;
    background: #dcdfe6;
    margin: 0 3px;
}
.rich-content {
    min-height: 120px;
    max-height: 260px;
    overflow-y: auto;
    padding: 8px 10px;
    outline: none;
    font-size: 14px;
    line-height: 1.6;
    color: #303133;
    word-break: break-word;
}
.rich-content:empty::before {
    content: attr(data-placeholder);
    color: #c0c4cc;
    pointer-events: none;
}
.rich-content :deep(p) {
    margin: 0 0 6px;
}
.rich-content :deep(h3) {
    margin: 8px 0 6px;
    font-size: 16px;
}
.rich-content :deep(ul),
.rich-content :deep(ol) {
    margin: 4px 0 8px;
    padding-left: 22px;
}
.rich-content :deep(a) {
    color: #409eff;
    text-decoration: underline;
}
</style>
