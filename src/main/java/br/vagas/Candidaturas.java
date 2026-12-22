package br.vagas;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/v1")
class Candidaturas {
    private final JdbcClient db;
    @org.springframework.beans.factory.annotation.Value("${vagas.edicao-direta:false}")
    private boolean edicaoDireta;

    Candidaturas(JdbcClient db) {
        this.db = db;
    }

    record Vaga(UUID id, String empresa, String cargo, String status, String disponibilidade, long versao) {}
    record Grupo(String status, long quantidade) {}
    record Edicao(@NotBlank @Pattern(regexp="C(0[0-9]|1[0-2])") String status, @NotNull @PositiveOrZero Long versao) {}

    @GetMapping("/candidaturas")
    List<Vaga> listar(@AuthenticationPrincipal Jwt jwt) {
        return db.sql("select id, empresa, cargo, status, disponibilidade, versao from candidatura where not arquivada and titular=? order by empresa,id")
            .param(jwt.getSubject()).query(Vaga.class).list();
    }

    @GetMapping("/analises/resumo")
    List<Grupo> resumo(@AuthenticationPrincipal Jwt jwt) {
        return db.sql("select status, count(*) as quantidade from candidatura where not arquivada and titular=? group by status order by status")
            .param(jwt.getSubject()).query(Grupo.class).list();
    }

    record Processos(long ativos, long encerradosEmpresa, long reprovados, long reaproveitamento,
                     long naoInscritos, long propostasOuAprovacoes, long desistencias, long indefinidos) {}

    @GetMapping("/analises/processos")
    Processos processos(@AuthenticationPrincipal Jwt jwt) {
        long ativos=0, encerrados=0, reprovados=0, acompanhamento=0;
        long semInscricao=0, propostas=0, desistencias=0, indefinidos=0;
        var grupos = db.sql("""
            select case when inscrito = false then 'C00' else status end as status, count(*) as quantidade
            from candidatura where not arquivada and titular=? group by inscrito, status
            """).param(jwt.getSubject()).query(Grupo.class).list();
        for (Grupo grupo : grupos) {
            long n = grupo.quantidade();
            switch (grupo.status()) {
                case "C01", "C02", "C03", "C04", "C05", "C11" -> ativos += n;
                case "C00" -> semInscricao += n;
                case "C06" -> propostas += n;
                case "C07" -> reprovados += n;
                case "C08" -> desistencias += n;
                case "C10" -> encerrados += n;
                case "C12" -> acompanhamento += n;
                default -> indefinidos += n;
            }
        }
        return new Processos(ativos, encerrados, reprovados, acompanhamento,
                             semInscricao, propostas, desistencias, indefinidos);
    }

    @PatchMapping("/candidaturas/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void editar(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Edicao dados) {
        if (!edicaoDireta) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        int alteradas = db.sql("update candidatura set status=?, versao=versao+1 where id=? and titular=? and versao=?")
            .params(dados.status().strip(), id, jwt.getSubject(), dados.versao()).update();
        if (alteradas == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Recarregue as candidaturas");
    }
}
