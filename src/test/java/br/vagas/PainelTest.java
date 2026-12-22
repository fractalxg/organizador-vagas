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
            .content(fim.replace("\"\"","\"https://example.org/email\""))).andExpect(status().isNoContent());
        api.perform(get(url+"/historico").with(user)).andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].evidencia").value("https://example.org/email"));
    }
    @Test void fichaEAnexos() throws Exception {
        db.update("insert into conta_google values('g5','web5')");
        var user=oidcLogin().idToken(t -> t.subject("g5"));
        var outra=oidcLogin().idToken(t -> t.subject("g6"));
        UUID id=UUID.randomUUID();
        db.update("""
            insert into candidatura(id,titular,id_vaga,empresa,cargo,status,dados_origem)
            values(?,'web5','V1','Empresa','Java','C01','[]')
            """,id);
        db.update("insert into evento(titular,id_evento,id_vaga,codigo,dados_origem) values('web5','A','V1','E08','[]')");
        String url="/painel/vagas/"+id;
        String dados="""
            {"versao":0,"vaga":{"empresa":"Teste","cargo":"Dev"},"campos":{"link":"https://example.org",
            "descricao":"Detalhes","prazo":"2027-01-20","acao":"Ligar","observacoes":"RH"}}
            """;
        api.perform(post(url+"/ficha").with(user).with(csrf()).contentType("application/json").content(dados))
            .andExpect(status().isNoContent());
        api.perform(post(url+"/ficha").with(user).with(csrf()).contentType("application/json").content(dados))
            .andExpect(status().isConflict());
        api.perform(post(url+"/correcoes").with(user).with(csrf()).contentType("application/json")
            .content("{\"evento\":\"A\",\"descricao\":\"Corrigido\",\"versao\":1}"))
            .andExpect(status().isNoContent());
        api.perform(multipart(url+"/anexos").file(new org.springframework.mock.web.MockMultipartFile(
            "arquivo","teste.txt","text/plain",new byte[]{42})).param("versao","2").with(user).with(csrf()))
            .andExpect(status().isNoContent());
        api.perform(get(url+"/ficha").with(user)).andExpect(jsonPath("$.campos.acao").value("Ligar"))
            .andExpect(jsonPath("$.revisoes[0].descricao").value("Corrigido"))
            .andExpect(jsonPath("$.arquivos[0].nome").value("teste.txt"));
        String arquivo=url+"/anexos/"+db.queryForObject("select id from anexo where vaga=?",UUID.class,id);
        api.perform(get(arquivo).with(user)).andExpect(content().bytes(new byte[]{42}));
        api.perform(get(arquivo).with(outra)).andExpect(status().isNotFound());
        api.perform(get(url+"/ficha").with(outra)).andExpect(status().isNotFound());
    }
    @Test void indicadoresPorConta() throws Exception {
        db.update("insert into conta_google values('g7','web7')");
        db.update("""
            insert into candidatura(id,titular,id_vaga,empresa,cargo,status,inscrito,dados_origem,detalhes)
            values(?,'web7','A','Teste','Dev','C02',true,'["","","","SIM","10/02/2026, 12:00:00","NÃO"]',
            '{"descricao":"JavaScript Kotlin Kotlin","prazo":"2027-02-20","acao":"Ligar"}')
            """,UUID.randomUUID());
        db.update("""
            insert into evento(titular,id_evento,id_vaga,codigo,dados_origem)
            values('web7','1','A','E01','["","","E01"]'),
            ('web7','2','A','E04','["","","E04","","","","","","","EXCLUÍDO"]')
            """);
        var user=oidcLogin().idToken(t->t.subject("g7"));
        api.perform(get("/painel/descricoes").with(user))
            .andExpect(jsonPath("$[0].descricao").value("JavaScript Kotlin Kotlin"));
        api.perform(get("/painel/descricoes").with(oidcLogin().idToken(t->t.subject("outro"))))
            .andExpect(jsonPath("$").isEmpty());
        api.perform(get("/painel/analises").with(user))
            .andExpect(jsonPath("$.inscritas").value(1)).andExpect(jsonPath("$.retornos").value(0))
            .andExpect(jsonPath("$.resultados[0].automatica").value(true))
            .andExpect(jsonPath("$.resultados[0].termos.length()").value(2))
            .andExpect(jsonPath("$.resultados.length()").value(1)).andExpect(jsonPath("$.resultados[0].retorno").value(false))
            .andExpect(jsonPath("$.tecnologias.Kotlin").value(1)).andExpect(jsonPath("$.tecnologias.Java").doesNotExist())
            .andExpect(jsonPath("$.meses['2026-02']").value(1)).andExpect(jsonPath("$.agenda[0].acao").value("Ligar"));
        db.update("""
            insert into evento(titular,id_evento,id_vaga,codigo,dados_origem)
            values('web7','3','A','E04','["","15/02/2026","E04"]'),
            ('web7','4','A','E02','["","13/02/2026","E02"]')
            """);
        api.perform(get("/painel/analises").with(user))
            .andExpect(jsonPath("$.resultados[0].primeiraResposta").value("2026-02-13"));
        db.update("update candidatura set arquivada=true where titular='web7'");
        api.perform(get("/painel/analises").with(user))
            .andExpect(jsonPath("$.resultados").isEmpty()).andExpect(jsonPath("$.agenda").isEmpty());
        api.perform(get("/painel/analises").with(oidcLogin().idToken(t->t.subject("outro"))))
            .andExpect(jsonPath("$.inscritas").value(0)).andExpect(jsonPath("$.agenda").isEmpty()).andExpect(jsonPath("$.resultados").isEmpty());
    }
    @Test void regrasDoLegado() throws Exception {
        db.update("insert into conta_google values('hist','historico')");
        UUID id=UUID.randomUUID();
        db.update("""
            insert into candidatura(id,titular,id_vaga,empresa,cargo,status,inscrito,disponibilidade,dados_origem)
            values(?,'historico','T1','Empresa','Dev','C01',true,'V01','[]')
            """,id);
        var user=oidcLogin().idToken(t->t.subject("hist"));
        String url="/painel/vagas/"+id+"/eventos";
        String[][] etapas={
            {"E02","Teste de Java","","","204","C03"},
            {"E03","Outra etapa","","","409","C03"},
            {"E03","Teste de Java","","","204","C04"},
            {"E04","Entrevista","","","204","C05"},
            {"E03","Concluída","C11","","400","C05"},
            {"E03","Concluída","C11","https://example.org/1","204","C11"},
            {"E07","Encerrada","C10","https://example.org/2","204","C10"},
            {"E04","Convite","","","409","C10"},
            {"E10","Banco de talentos","C12","https://example.org/3","204","C12"}
        };
        int versao=0;
        for(var e:etapas){
            var pedido=new VagasWeb.Registro((long)versao,e[0],e[1],e[3],e[2],"","");
            api.perform(post(url).with(user).with(csrf()).contentType("application/json")
                .content(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(pedido)))
                .andExpect(status().is(Integer.parseInt(e[4])));
            if("204".equals(e[4]))versao++;
            org.junit.jupiter.api.Assertions.assertEquals(e[5],db.queryForObject("select status from candidatura where id=?",String.class,id));
        }
        org.junit.jupiter.api.Assertions.assertEquals(7,db.queryForObject("select count(*) from evento where titular='historico'",Integer.class));
    }
}
