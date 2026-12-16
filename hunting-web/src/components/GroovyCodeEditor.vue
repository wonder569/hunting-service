<template>
  <div ref="host" class="groovy-code-editor" :style="{ height }"></div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { basicSetup } from 'codemirror'
import { indentUnit } from '@codemirror/language'
import { indentWithTab } from '@codemirror/commands'
import { EditorState, Transaction } from '@codemirror/state'
import { EditorView, keymap, placeholder } from '@codemirror/view'
import { oneDark } from '@codemirror/theme-one-dark'
import { groovy } from 'codemirror-lang-groovy'

const props = withDefaults(defineProps<{
  modelValue: string
  height?: string
  placeholder?: string
}>(), {
  height: '420px',
  placeholder: '',
})

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

const host = ref<HTMLElement | null>(null)
const view = shallowRef<EditorView | null>(null)

onMounted(() => {
  if (!host.value) return
  view.value = new EditorView({
    doc: props.modelValue ?? '',
    extensions: [
      basicSetup,
      groovy(),
      oneDark,
      indentUnit.of('    '),
      EditorState.tabSize.of(4),
      EditorView.lineWrapping,
      keymap.of([indentWithTab]),
      placeholder(props.placeholder),
      EditorView.updateListener.of((update) => {
        if (update.docChanged) {
          emit('update:modelValue', update.state.doc.toString())
        }
      }),
    ],
    parent: host.value,
  })
})

watch(
  () => props.modelValue,
  (value) => {
    const editor = view.value
    if (!editor) return
    const current = editor.state.doc.toString()
    if (value !== current) {
      editor.dispatch({
        changes: { from: 0, to: current.length, insert: value ?? '' },
        annotations: Transaction.addToHistory.of(false),
      })
    }
  },
)

onBeforeUnmount(() => {
  view.value?.destroy()
  view.value = null
})
</script>

<style scoped>
.groovy-code-editor {
  width: 100%;
  overflow: hidden;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  background: #282c34;
}

.groovy-code-editor :deep(.cm-editor) {
  height: 100%;
}

.groovy-code-editor :deep(.cm-editor.cm-focused) {
  outline: none;
}

.groovy-code-editor :deep(.cm-scroller) {
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, 'Courier New', monospace;
  font-size: 13px;
  line-height: 1.55;
}
</style>
