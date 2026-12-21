package br.vagas;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static br.vagas.Historico.*;

class HistoricoTest {
    Evento evento(String codigo, String nome) {
        return new Evento(null,codigo,nome,codigo.equals("E03"),false,true,null);
    }

    @Test void anuncioEncerradoPreservaProcesso() {
        var eventos = List.of(evento("E01","Auto"),evento("E07","Fim"));
        assertEquals(new Resultado("C02","V02",List.of()),consolidar(eventos,true,"V01"));
        assertEquals("C00",consolidar(eventos,false,"V01").processo());
    }

    @Test void etapas() {
        var aberto = evento("E02"," Teste  Java ");
        var entrevista = evento("E04","Convite");
        assertEquals(List.of("teste java"),consolidar(List.of(aberto,entrevista),true,"V00").pendencias());
        var fim = evento("E03","teste java");
        assertEquals("C04",consolidar(List.of(aberto,fim),true,"V00").processo());
        assertEquals("C11",consolidar(List.of(aberto,fim,entrevista,evento("E03","[C11] Feita"),entrevista),true,"V00").processo());
    }

    @Test void auditoria() {
        var audit = new Evento(null,"E10","Fim",false,false,true,
            "[{\"origemEventoId\":\"abc\",\"statusNovo\":\"C10\"}]");
        var excluido = new Evento(null,"E06","Erro",false,true,false,null);
        assertEquals("C10",consolidar(List.of(audit,excluido,evento("E04","Convite")),true,"V00").processo());
        assertEquals("C12",consolidar(List.of(evento("E10","[C12] Outra vaga")),true,"V00").processo());
    }
}
