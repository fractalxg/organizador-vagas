package br.vagas;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("desktop")
@SpringBootTest(properties={"trilha.offline=true","spring.datasource.url=jdbc:h2:mem:sync;MODE=PostgreSQL"})
class SincroniaTest {
    @Autowired JdbcClient db;
    @Autowired Sincronia sync;
    @MockitoBean Sheets sheets;

    private List<String> linha(String empresa){
        var r=new ArrayList<>(Collections.nCopies(22,""));
        r.set(0,empresa);r.set(1,"Cargo");r.set(3,"SIM");
        r.set(13,"V001");r.set(14,"V00");r.set(15,"C01");
        return r;
    }

    @Test void validaDuplicadas(){
        var lote=new Importacoes.Lote(List.of(linha("A"),linha("B")),List.of());
        assertThrows(ResponseStatusException.class,()->Sincronia.agrupar(lote));
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void automatico() throws Exception {
        var a=new Importacoes.Lote(List.of(linha("A")),List.of());
        when(sheets.alvo()).thenReturn("teste");
        when(sheets.ler(null,"teste")).thenReturn(a);
        assertEquals(0,sync.automatico());
        verify(sheets).backup(any());
        assertEquals(0,sync.automatico());
        db.sql("update candidatura set cargo='Outro'").update();
        assertEquals(0,sync.automatico());
        verify(sheets).enviar(null,"teste",List.of(Map.of("range","'Página1'!B2","values",List.of(List.of("Outro")))));
        when(sheets.ler(null,"teste")).thenReturn(new Importacoes.Lote(List.of(),List.of()));
        assertEquals(1,sync.automatico());
        verify(sheets,times(1)).enviar(isNull(),anyString(),any());
    }
    @org.springframework.transaction.annotation.Transactional
    @Test void revisao() throws Exception {
        var session=new MockHttpSession();
        var a=new Importacoes.Lote(List.of(linha("A")),List.of());
        var b=new Importacoes.Lote(List.of(linha("B")),List.of());
        when(sheets.alvo()).thenReturn("teste");
        when(sheets.ler(session,"teste")).thenReturn(a);
        var selecao=List.of("V001");
        var pedido=new Sincronia.Pedido((UUID)sync.previa(session).get("numero"),selecao);
        when(sheets.ler(session,"teste")).thenReturn(b);
        assertThrows(ResponseStatusException.class,()->sync.aplicar(session,pedido));
        assertEquals(0,db.sql("select count(*) from candidatura").query(Integer.class).single());
        sync.aplicar(session,new Sincronia.Pedido((UUID)sync.previa(session).get("numero"),selecao));
        assertEquals(List.of(),sync.previa(session).get("itens"));
        db.sql("update candidatura set cargo='Outro',versao=1").update();
        when(sheets.ler(session,"teste")).thenReturn(a);
        var conflito=sync.previa(session);
        assertTrue(conflito.get("itens").toString().contains("conflito"));
        assertThrows(ResponseStatusException.class,()->sync.aplicar(session,
            new Sincronia.Pedido((UUID)conflito.get("numero"),selecao)));
        when(sheets.ler(session,"teste")).thenReturn(b);
        var envio=new Sincronia.Pedido((UUID)sync.previa(session).get("numero"),selecao);
        verify(sheets,never()).enviar(any(),anyString(),argThat(x->!x.isEmpty()));
        sync.aplicar(session,envio);
        verify(sheets).enviar(session,"teste",List.of(Map.of("range","'Página1'!B2","values",List.of(List.of("Outro")))));
        assertThrows(ResponseStatusException.class,()->sync.aplicar(session,envio));
    }
    @Test @org.springframework.transaction.annotation.Transactional
    void lixeiraPausaEnvioERecebimento() throws Exception {
        when(sheets.alvo()).thenReturn("teste");
        when(sheets.ler(null,"teste")).thenReturn(new Importacoes.Lote(List.of(linha("A")),List.of()));
        sync.automatico();
        db.sql("update candidatura set arquivada=true,cargo='Outro'").update();
        assertEquals(0,sync.automatico());
        verify(sheets,never()).enviar(isNull(),anyString(),any());
        db.sql("update candidatura set arquivada=false").update();
        sync.automatico();
        verify(sheets).enviar(isNull(),anyString(),any());
    }

    @Test void falhaNoBackupImpedeImportacao() throws Exception {
        var lote=new Importacoes.Lote(List.of(linha("A")),List.of());
        when(sheets.alvo()).thenReturn("teste");
        when(sheets.ler(null,"teste")).thenReturn(lote);
        doThrow(new java.io.IOException()).when(sheets).backup(any());
        assertThrows(java.io.IOException.class,sync::automatico);
        assertEquals(0,db.sql("select count(*) from candidatura").query(Integer.class).single());
        verify(sheets,never()).enviar(isNull(),anyString(),any());
    }
    @Test void bloqueiaRemocaoEConflito(){
        var base=new Sincronia.Grupo(linha("Original"),List.of());
        var remoto=new Sincronia.Grupo(linha("Google"),List.of());
        var local=new Sincronia.Local(UUID.randomUUID(),1,base,base);
        assertEquals("conflito",Sincronia.direcao(local,null));
        assertEquals("receber",Sincronia.direcao(local,remoto));
        assertEquals("conflito",Sincronia.direcao(new Sincronia.Local(local.id(),2,base,
            new Sincronia.Grupo(linha("PC"),List.of())),remoto));
        assertEquals("enviar",Sincronia.direcao(new Sincronia.Local(local.id(),0,null,base),null));
    }
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    @SuppressWarnings({"rawtypes","unchecked"})
    @Test @org.springframework.transaction.annotation.Transactional
    void anexosNosDoisSentidos() throws Exception {
        var http=mock(java.net.http.HttpClient.class);
        var drive=new Evidencias(db,json,tx,sheets,http){
            @Override String pasta(){return "pastaTeste123456";}
        };
        when(sheets.alvo()).thenReturn("teste");
        when(sheets.ler(null,"teste")).thenReturn(new Importacoes.Lote(List.of(linha("A")),List.of()));
        sync.automatico();
        var id=db.sql("select id from candidatura").query(UUID.class).single();
        var e=List.of("V001","2026-10-06T12:00:00Z","E08","Arquivo","Usuário","","","","evidencia","ATIVO","","");
        db.sql("insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values('local','evidencia','V001','E08',?,1)")
            .param(json.writeValueAsString(e)).update();
        db.sql("insert into anexo(id,vaga,nome,conteudo,evento) values(?,?,'foto.txt',?,'evidencia')")
            .params(UUID.randomUUID(),id,new byte[]{12}).update();
        assertTrue(drive.pendente());
        drive.enviar();
        sync.automatico();
        verify(sheets,never()).enviar(isNull(),anyString(),any());
        when(sheets.tokenDrive()).thenReturn("teste");
        when(sheets.driveAtivo()).thenReturn(true);
        when(http.send(any(),any())).thenAnswer(call->{
            java.net.http.HttpRequest req=call.getArgument(0);
            String u=req.uri().toString();
            java.net.http.HttpResponse r=mock(java.net.http.HttpResponse.class);
            when(r.statusCode()).thenReturn(200);
            if(u.contains("generateIds"))when(r.body()).thenReturn("{\"ids\":[\"arquivoTeste1234\"]}");
            else if(u.contains("uploadType"))assertEquals("POST",req.method());
            else if(u.contains("alt=media"))when(r.body()).thenReturn(new java.io.ByteArrayInputStream(new byte[]{12}));
            else if(u.contains("arquivoTeste1234"))when(r.body()).thenReturn("""
                {"name":"foto.txt","parents":["pastaTeste123456"],"mimeType":"text/plain","size":"1","trashed":false}
                """);
            else when(r.body()).thenReturn("""
                {"name":"Organizador de Vagas - Evidências","trashed":false,"ownedByMe":true,"shared":false}
                """);
            return r;
        });
        drive.enviar();
        assertFalse(drive.pendente());
        sync.automatico();
        verify(sheets).enviar(isNull(),eq("teste"),argThat(changes->changes.toString().contains("drive.google.com/file/d/arquivoTeste1234/view")));
        db.sql("delete from anexo where vaga=?").param(id).update();
        drive.receber();drive.receber();
        assertEquals(1,db.sql("select count(*) from anexo where vaga=?").param(id).query(Integer.class).single());
    }
    @Autowired VagasWeb vagas;
    @Autowired Analises analises;

    @Test @org.springframework.transaction.annotation.Transactional
    void revisaoPreservaLinhaERecalcula() throws Exception {
        var sessao=new org.springframework.security.authentication.TestingAuthenticationToken("local","teste");
        var convite=List.of("V001","05/10/2026, 09:10:00","E04","Entrevista","RH","https://example.org","","Não se aplica","ev1","ATIVO","","");
        var r=linha("Empresa");r.set(15,"C05");r.set(7,"SIM");r.set(5,"SIM");
        when(sheets.alvo()).thenReturn("teste");
        when(sheets.ler(null,"teste")).thenReturn(new Importacoes.Lote(List.of(r),List.of(convite)));
        sync.automatico();
        var id=db.sql("select id from candidatura").query(UUID.class).single();
        vagas.revisar(sessao,id,new VagasWeb.AlterarEvento(0L,"ev1",false,"Entrevista técnica","https://example.org","",""));
        assertTrue(vagas.historico(sessao,id).getFirst().auditoria().contains("Entrevista"));
        vagas.revisar(sessao,id,new VagasWeb.AlterarEvento(1L,"ev1",true,null,null,null,null));
        assertEquals(0,analises.analisar(sessao).entrevistas());
        sync.automatico();
        verify(sheets).enviar(isNull(),eq("teste"),argThat(l->l.toString().contains("'Histórico'!J2")
            &&l.toString().contains("EXCLUÍDO")&&l.toString().contains("'Histórico'!K2")&&!l.toString().contains("'Histórico'!A3")));
    }
}
