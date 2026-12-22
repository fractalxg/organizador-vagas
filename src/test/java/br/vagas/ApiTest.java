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

@SpringBootTest(properties={"vagas.edicao-direta=true","DB_URL=${TEST_DB:jdbc:h2:mem:vagas;MODE=PostgreSQL}","DB_USER=sa","DB_PASSWORD=${TEST_PASSWORD:}",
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
            java.util.UUID.fromString(id),"ana","Empresa","Dev","C01");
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
    @Test
    void importacao() throws Exception {
        for (String nome : new String[]{"web","android"}) {
            when(decoder.decode(nome)).thenReturn(Jwt.withTokenValue(nome).header("alg","RS256")
                .subject("importador").claim("scope",nome.equals("web")?"vagas:importar":"vagas:editar").build());
        }
        var v = new java.util.ArrayList<>(java.util.Collections.nCopies(22,""));
        v.set(0,"Empresa"); v.set(1,"Dev"); v.set(3,"SIM"); v.set(13,"V1"); v.set(14,"V00"); v.set(15,"C01");
        var e = new java.util.ArrayList<>(java.util.Collections.nCopies(12,""));
        e.set(0,"V1"); e.set(2,"E08"); e.set(8,"evento1");
        String body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
            java.util.Map.of("vagas",java.util.List.of(v),"eventos",java.util.List.of(e)));
        String url="/api/v1/importacoes";
        String gravar=url+"?confirmar=true";
        api.perform(post(gravar).header("Authorization","Bearer android").contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        api.perform(post(gravar).header("Authorization","Bearer web").contentType("application/json").content(body.replace("E08","E99")))
            .andExpect(status().isBadRequest());
        for (int i=0;i<3;i++) {
            api.perform(post(i==0?url:gravar).header("Authorization","Bearer web").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.novos").value(i==2?0:2));
        }
        api.perform(post(gravar).header("Authorization","Bearer web").contentType("application/json").content(body.replace("Dev","QA")))
            .andExpect(status().isConflict());
    }
}
