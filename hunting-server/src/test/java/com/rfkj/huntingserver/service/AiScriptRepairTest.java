package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.config.AiConfig;
import com.rfkj.huntingserver.dto.AiRepairScriptForm;
import com.rfkj.huntingserver.web.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AiScriptRepairTest {
    @Test
    void returnsDraftAndSendsOriginalContextWithoutInvokingScriptPersistence() throws Exception {
        var scripts = mock(GroovyScriptService.class);
        var probe = mock(DomProbeService.class);
        var service = spy(new AiScriptGenerateService(new AiConfig(), scripts, probe));
        try {
            doReturn("```groovy\nreturn [name: 'tool']\n```").when(service).callModel(anyString(), anyString());
            assertEquals("return [name: 'tool']", service.repair(new AiRepairScriptForm(
                    " 修复空值 ", "  original\n", "{\"id\":1}", "NullPointerException\nline 12")));
            var instructions = ArgumentCaptor.forClass(String.class);
            var context = ArgumentCaptor.forClass(String.class);
            verify(service).callModel(instructions.capture(), context.capture());
            var body = new ObjectMapper().readTree(context.getValue());
            assertTrue(instructions.getValue().contains("最小改动"));
            assertEquals("修复空值", body.path("goal").asText());
            assertEquals("  original\n", body.path("scriptContent").asText());
            assertEquals("{\"id\":1}", body.path("originalInput").asText());
            assertEquals("NullPointerException\nline 12", body.path("originalOutput").asText());
            verifyNoInteractions(scripts, probe);
        } finally {
            service.close();
        }
    }

    @Test
    void rejectsInvalidInputsBeforeModelAndDoesNotReturnEmptyDraft() {
        var service = spy(new AiScriptGenerateService(new AiConfig(), mock(GroovyScriptService.class), mock(DomProbeService.class)));
        try {
            assertThrows(ApiException.class, () -> service.repair(new AiRepairScriptForm(" ", "script", null, null)));
            assertThrows(ApiException.class, () -> service.repair(new AiRepairScriptForm("goal", " ", null, null)));
            assertThrows(ApiException.class, () -> service.repair(new AiRepairScriptForm("goal", "script", null, "x".repeat(20_001))));
            verify(service, never()).callModel(anyString(), anyString());
            doReturn("```groovy\n \n```").when(service).callModel(anyString(), anyString());
            assertThrows(ApiException.class, () -> service.repair(new AiRepairScriptForm("goal", "script", null, null)));
        } finally {
            service.close();
        }
    }
}
