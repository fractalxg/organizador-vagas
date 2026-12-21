package br.vagas;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("google")
@AutoConfigureMockMvc
@SpringBootTest(properties={"DB_URL=${TEST_DB:jdbc:h2:mem:painel;MODE=PostgreSQL}","DB_USER=sa",
    "DB_PASSWORD=${TEST_PASSWORD:}","JWT_ISSUER=https://example.org","JWT_AUDIENCE=vagas",
    "GOOGLE_CLIENT_ID=teste","GOOGLE_CLIENT_SECRET=teste"})
class PainelTest {
    @Autowired MockMvc api;
    @Autowired JdbcTemplate db;
    @MockitoBean JwtDecoder decoder;

    @Test void sessao() throws Exception {
        String url="/painel/dados";
        api.perform(get("/oauth2/authorization/google")).andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrlPattern("https://accounts.google.com/**"));
        api.perform(get(url)).andExpect(status().isUnauthorized());
        db.update("insert into conta_google values('google1','web1')");
        for (String dono : new String[]{"web1","web2"})
            db.update("insert into candidatura(id,titular,empresa,cargo,status) values(?,?,?,?,?)",
                UUID.randomUUID(),dono,dono,"Java","C03");
        api.perform(get(url).with(oidcLogin().idToken(t -> t.subject("google1"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.vagas.length()").value(1))
            .andExpect(jsonPath("$.vagas[0].empresa").value("web1")).andExpect(jsonPath("$.csrf").isString());
        api.perform(get(url).with(oidcLogin().idToken(t -> t.subject("web1"))))
            .andExpect(jsonPath("$.vinculada").value(false)).andExpect(jsonPath("$.vagas").isEmpty());
        api.perform(post("/logout").with(oidcLogin())).andExpect(status().isForbidden());
        api.perform(get("/api/v1/candidaturas").with(oidcLogin())).andExpect(status().isForbidden());
    }
    @Test void cadastro() throws Exception {
        db.update("insert into conta_google values('g2','web3')");
        var user=oidcLogin().idToken(t -> t.subject("g2"));
        String url="/painel/vagas";
        String dados="{\"empresa\":\"ABC\",\"cargo\":\"Java\"}";
        api.perform(post(url).with(user).contentType("application/json").content(dados))
            .andExpect(status().isForbidden());
        api.perform(post(url).with(user).with(csrf()).contentType("application/json").content(dados))
            .andExpect(status().isCreated());
        api.perform(post(url).with(user).with(csrf()).contentType("application/json").content(dados.toLowerCase()))
            .andExpect(status().isConflict());
        String vaga=url+"/"+db.queryForObject("select id from candidatura where titular='web3'",UUID.class);
        for(int esperado:new int[]{204,409})
            api.perform(post(vaga+"/confirmacao").with(user).with(csrf()).contentType("application/json")
                .content("{\"versao\":0}")).andExpect(status().is(esperado));
        api.perform(get(vaga+"/historico").with(user)).andExpect(jsonPath("$[0].codigo").value("E08"))
            .andExpect(jsonPath("$.length()").value(1));
        api.perform(get(vaga+"/historico").with(oidcLogin().idToken(t -> t.subject("outra"))))
            .andExpect(jsonPath("$").isEmpty());
    }
    @Test void acompanhaImportada() throws Exception {
        db.update("insert into conta_google values('g3','web4')");
        UUID id=UUID.randomUUID();
        db.update("""
            insert into candidatura(id,titular,id_vaga,empresa,cargo,status,inscrito,disponibilidade,dados_origem)
            values(?,'web4','V99','Exemplo','Backend','C01',true,'V01','[]')
            """,id);
        var user=oidcLogin().idToken(t -> t.subject("g3"));
        String url="/painel/vagas/"+id;
        String corpo="""
            {"versao":0,"codigo":"E07","descricao":"Encerramento","evidencia":""}
            """;
        api.perform(post(url+"/eventos").with(user).with(csrf()).contentType("application/json").content(corpo))
            .andExpect(status().isNoContent());
        org.junit.jupiter.api.Assertions.assertEquals("C01",db.queryForObject(
            "select status from candidatura where id=? and disponibilidade='V02'",String.class,id));
        api.perform(post(url+"/eventos").with(user).with(csrf()).contentType("application/json").content(corpo))
            .andExpect(status().isConflict());
        String fim=corpo.replace(":0",":1").replace("E07","E06");
        api.perform(post(url+"/eventos").with(user).with(csrf()).contentType("application/json").content(fim))
            .andExpect(status().isBadRequest());
        api.perform(post(url+"/eventos").with(user).with(csrf()).contentType("application/json")
            .content(fim.replace("\"\"","\"Email recebido\""))).andExpect(status().isNoContent());
        api.perform(get(url+"/historico").with(user)).andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].evidencia").value("Email recebido"));
    }
}
