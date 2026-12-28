<template>
  <el-form
    ref="formRef"
    :model="formDataInternal"
    :rules="rules"
    label-width="100px"
    class="app-form"
    :class="{ 'app-form--grid': gridLayout }"
    :inline="inline && !gridLayout"
  >
    <el-form-item
      v-for="item in formItems"
      :key="item.prop"
      :label="item.label"
      :prop="item.prop"
      :style="fieldStyle(item)"
    >
      <el-input
        v-if="item.type === 'input'"
        v-model="formDataInternal[item.prop]"
        :placeholder="item.placeholder || `请输入${item.label}`"
        :disabled="item.disabled"
      />
      <el-select
        v-else-if="item.type === 'select'"
        v-model="formDataInternal[item.prop]"
        :placeholder="item.placeholder || `请选择${item.label}`"
        :disabled="item.disabled"
        clearable
      >
        <el-option
          v-for="option in item.options || []"
          :key="String(option.value)"
          :label="option.label"
          :value="option.value"
        />
      </el-select>
      <el-date-picker
        v-else-if="item.type === 'date'"
        v-model="formDataInternal[item.prop]"
        type="date"
        value-format="YYYY-MM-DD"
        :placeholder="item.placeholder || `请选择${item.label}`"
        :disabled="item.disabled"
      />
      <el-input
        v-else-if="item.type === 'textarea'"
        v-model="formDataInternal[item.prop]"
        type="textarea"
        :rows="item.rows ?? 3"
        :placeholder="item.placeholder || `请输入${item.label}`"
        :disabled="item.disabled"
      />
      <el-input
        v-else-if="item.type === 'number'"
        v-model="formDataInternal[item.prop]"
        type="number"
        :min="item.min"
        :placeholder="item.placeholder || `请输入${item.label}`"
        :disabled="item.disabled"
      />
      <el-input
        v-else
        v-model="formDataInternal[item.prop]"
        type="password"
        show-password
        autocomplete="new-password"
        :placeholder="item.placeholder || `请输入${item.label}`"
        :disabled="item.disabled"
      />
    </el-form-item>
    <el-form-item v-if="slots['btn']" label-width="0">
      <slot name="btn" :resetForm="resetForm" :submitForm="submitForm"></slot>
    </el-form-item>
  </el-form>
</template>

<script setup lang="ts">
import { computed, reactive, ref, useSlots, watch } from "vue";
import {
  ElDatePicker,
  ElForm,
  ElFormItem,
  ElInput,
  ElOption,
  ElSelect,
  type FormInstance,
  type FormRules,
} from "element-plus";
import type { FormItem } from "./types";
const slots = useSlots()

const props = defineProps<{
  formItems: FormItem[];
  formData: object;
  submitText?: string;
  resetText?: string;
  inline?: boolean;
}>();


const gridLayout = computed(() => props.formItems.some((item) => item.col !== undefined || item.row === true));

function fieldStyle(item: FormItem) {
  if (!gridLayout.value) return { width: item.wide ? '100%' : '250px' };
  const span = item.row || item.wide ? 24 : Math.min(24, Math.max(1, Math.trunc(item.col ?? 24)));
  return { '--field-span': span, '--field-padding': span === 24 ? '0' : '12px' };
}

const formRef = ref<FormInstance>();
const formDataInternal = reactive<Record<string, any>>({});

const rules = computed<FormRules>(() => {
  const result: FormRules = {};
  for (const item of props.formItems) {
    if (!item.required) continue;
    result[item.prop] = [
      {
        required: true,
        message: `请输入或选择${item.label}`,
        trigger: ["blur", "change"],
      },
    ];
  }
  return result;
});

watch(
  () => props.formData,
  (value) => {
    Object.keys(formDataInternal).forEach(
      (key) => delete formDataInternal[key],
    );
    Object.assign(formDataInternal, value || {});
  },
  { immediate: true, deep: true },
);

function submitForm() {
  return new Promise((resolve, reject) => {
    formRef.value?.validate((valid: boolean, invalidFields) => {
      if (valid) {
        const payload: Record<string, unknown> = { ...formDataInternal };
        for (const item of props.formItems) {
          if (item.type !== "number") continue;
          const value = payload[item.prop];
          const converted = Number(value);
          payload[item.prop] =
            value === "" ||
            value === null ||
            value === undefined ||
            Number.isNaN(converted)
              ? undefined
              : converted;
        }
        resolve(payload);
      } else {
        reject(invalidFields);
      }
    });
  });
}

function resetForm() {
  Object.assign(formDataInternal, props.formData || {});
  formRef.value?.clearValidate();
}


defineExpose({
  resetForm,
  submitForm
})

</script>

<style scoped>
.app-form--grid {
  display: grid;
  container-type: inline-size;
  grid-template-columns: repeat(24, minmax(0, 1fr));
  row-gap: 18px;
}

.app-form--grid > .el-form-item {
  grid-column: span var(--field-span, 24);
  min-width: 0;
  margin: 0;
  padding-inline-end: var(--field-padding, 0);
}

@container (max-width: 560px) {
  .app-form--grid > .el-form-item {
    grid-column: 1 / -1;
    padding-inline-end: 0;
  }
}
</style>

