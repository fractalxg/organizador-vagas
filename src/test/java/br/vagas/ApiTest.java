package br.vagas;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"vagas.edicao-direta=true","DB_URL=jdbc:h2:mem:vagas;MODE=PostgreSQL","DB_USER=sa","DB_PASSWORD=",
    "JWT_ISSUER=https://example.org","JWT_AUDIENCE=vagas"})
@AutoConfigureMockMvc
class ApiTest {
    @Autowired MockMvc api;
    @Autowired JdbcTemplate db;
    @MockitoBean JwtDecoder decoder;

    @Test
    void isolamentoEEdicao() throws Exception {
        String id = java.util.UUID.randomUUID().toString();
        db.update("insert into candidatura(id,titular,empresa,cargo,status) values(?,?,?,?,?)",
            id,"ana","Empresa","Dev","C01");
        for (String nome : new String[]{"ana","bia","muse"}) {
            when(decoder.decode(nome)).thenReturn(Jwt.withTokenValue(nome).header("alg","RS256")
                .subject(nome.equals("muse") ? "ana" : nome)
                .claim("scope",nome.equals("muse") ? "analises:ler" : "vagas:ler vagas:editar").build());
        }
        String url="/api/v1/candidaturas";
        api.perform(get(url)).andExpect(status().isUnauthorized());
        api.perform(get(url).header("Authorization","Bearer bia")).andExpect(content().json("[]",true));
        api.perform(get(url).header("Authorization","Bearer ana")).andExpect(jsonPath("$[0].versao").value(0));
        api.perform(post(url).header("Authorization","Bearer ana")).andExpect(status().isForbidden());
        int i=0;
        for (String nome : new String[]{"muse","bia","ana","ana"}) {
            api.perform(patch(url+"/"+id).header("Authorization","Bearer "+nome)
                .contentType("application/json").content("{\"status\":\"C05\",\"versao\":0}"))
                .andExpect(status().is(new int[]{403,409,204,409}[i++]));
        }
        api.perform(get("/api/v1/analises/resumo").header("Authorization","Bearer muse"))
            .andExpect(jsonPath("$[0].status").value("C05"));
    }

    @Test
    void classificaSemConfundirAnuncioEncerradoComReprovacao() throws Exception {
        for (int i=0; i<=12; i++) {
            db.update("insert into candidatura(id,titular,empresa,cargo,status,disponibilidade) values(?,?,?,?,?,?)",
                java.util.UUID.randomUUID(),"teste","Empresa","Dev","C%02d".formatted(i),"V02");
        }
        when(decoder.decode("painel")).thenReturn(Jwt.withTokenValue("painel").header("alg","RS256")
            .subject("teste").claim("scope","analises:ler").build());
        api.perform(get("/api/v1/analises/processos").header("Authorization","Bearer painel"))
            .andExpect(status().isOk()).andExpect(content().json("""
                {"ativos":6,"encerradosEmpresa":1,"reprovados":1,"reaproveitamento":1,
                 "naoInscritos":1,"propostasOuAprovacoes":1,"desistencias":1,"indefinidos":1}
                """,true));
    }
}
