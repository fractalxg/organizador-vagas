package br.vagas;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("desktop")
@AutoConfigureMockMvc
@SpringBootTest(properties={"trilha.offline=true","spring.datasource.url=jdbc:h2:mem:integracoes;MODE=PostgreSQL"})
class ApiLocalTest {
    @Autowired MockMvc api;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    @MockitoBean Sheets sheets;
    String token(String perfil)throws Exception{
        var r=api.perform(post("/painel/api/"+perfil+"/gerar").with(user("local")).with(csrf()))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(r.getResponse().getContentAsString()).get("token").asText();
    }
    @Test void permissoes()throws Exception{
        api.perform(get("/api/v1/vagas")).andExpect(status().isUnauthorized());
        api.perform(post("/painel/api/muse/gerar").with(user("local"))).andExpect(status().isForbidden());
        String muse=token("muse");
        api.perform(get("/api/v1/vagas").header("Authorization",muse)).andExpect(status().isForbidden());
        api.perform(get("/api/v1/analises/indicadores").header("Authorization",muse))
            .andExpect(status().isOk()).andExpect(jsonPath("$.agenda").doesNotExist());
        api.perform(post("/mcp").header("Authorization",muse).contentType("application/json")
            .content("{\"id\":2,\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"name\":\"indicadores\"}}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.result.content[0].type").value("text"));
        api.perform(post("/painel/api/muse/revogar").with(user("local")).with(csrf())).andExpect(status().isOk());
        api.perform(get("/api/v1/analises/resumo").header("Authorization",muse)).andExpect(status().isUnauthorized());
    }
    @Test void edicao()throws Exception{
        UUID id=UUID.randomUUID();
        db.sql("insert into candidatura(id,titular,id_vaga,empresa,cargo,status) values(?,'local','abc','Exemplo','Java','C00')").param(id).update();
        String antigo=token("kotlin"),k=token("kotlin"),url="/api/v1/vagas/"+id;
        api.perform(get(url).header("Authorization",antigo)).andExpect(status().isUnauthorized());
        api.perform(post("/api/v1/vagas").header("Authorization",k)).andExpect(status().isForbidden());
        String corpo="""
            {"versao":0,"vaga":{"empresa":"Exemplo","cargo":"Kotlin"},"campos":{"link":"","acao":"","prazo":"","descricao":"","observacoes":""}}
            """;
        api.perform(patch(url).header("Authorization",k).contentType("application/json").content(corpo)).andExpect(status().isNoContent());
        api.perform(patch(url).header("Authorization",k).contentType("application/json").content(corpo)).andExpect(status().isConflict());
        api.perform(get(url).header("Authorization",k)).andExpect(jsonPath("$.vaga.cargo").value("Kotlin"));
        db.sql("update candidatura set arquivada=true where id=?").param(id).update();
        api.perform(get(url).header("Authorization",k)).andExpect(status().isNotFound());
    }
}
