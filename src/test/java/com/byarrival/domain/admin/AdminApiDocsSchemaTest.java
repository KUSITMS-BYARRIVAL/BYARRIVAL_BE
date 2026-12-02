package com.byarrival.domain.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.byarrival.support.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 어드민 응답 스키마 이름이 서로 겹쳐 스웨거에서 덮어써지지 않는지 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class AdminApiDocsSchemaTest {

    private static final String SCHEMAS = "$.components.schemas.";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void 기사_회원_에디터_픽_응답은_각자_고유한_스키마_이름을_쓴다() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath(SCHEMAS + "AdminArticlePage.properties.counts.$ref")
                .value("#/components/schemas/AdminArticleTabCounts"))
            .andExpect(jsonPath(SCHEMAS + "AdminArticlePage.properties.articles.items.$ref")
                .value("#/components/schemas/AdminArticleItem"))
            .andExpect(jsonPath(SCHEMAS + "AdminArticleTabCounts.properties.exposed").exists())
            .andExpect(jsonPath(SCHEMAS + "AdminArticleItem.properties.collectedAt").exists())
            .andExpect(jsonPath(SCHEMAS + "AdminMemberPage.properties.members.items.$ref")
                .value("#/components/schemas/AdminMemberItem"))
            .andExpect(jsonPath(SCHEMAS + "AdminMemberItem.properties.memberId").exists())
            .andExpect(jsonPath(SCHEMAS + "AdminEditorPickItem.properties.editorPickId").exists())
            .andExpect(jsonPath(SCHEMAS + "Page").doesNotExist())
            .andExpect(jsonPath(SCHEMAS + "Item").doesNotExist());
    }

    @Test
    void 어드민_로그인은_실패와_잠금_응답을_스웨거에_보여_준다() throws Exception {
        String login = "$.paths['/api/admin/auth/login'].post.responses";
        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath(login + "['200']").exists())
            .andExpect(jsonPath(login + "['401'].content['application/json'].examples").exists())
            .andExpect(jsonPath(login + "['423'].content['application/json'].examples").exists());
    }
}
