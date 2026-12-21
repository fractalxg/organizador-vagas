package br.vagas;

import java.time.Instant;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Profile("google")
@RestController
@RequestMapping("/painel/vagas")
class VagasWeb {
    private final JdbcClient db;
    private final ObjectMapper json;

    VagasWeb(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    record Nova(@NotBlank @Size(max=500) String empresa, @NotBlank @Size(max=500) String cargo) {}
    record Evento(String data,String codigo,String descricao,String situacao) {}
    record Confirmacao(@NotNull @PositiveOrZero Long versao) {}

    private String titular(OidcUser conta) {
        return db.sql("select titular from conta_google where google_sub=? for update")
            .param(conta.getSubject()).query(String.class).optional()
            .orElseThrow(() -> new ResponseStatusException(FORBIDDEN));
    }

    private static String normalizar(String texto) {
        return texto.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    @PostMapping
    @ResponseStatus(CREATED)
    @Transactional
    public UUID cadastrar(@AuthenticationPrincipal OidcUser conta, @Valid @RequestBody Nova vaga) {
        String dono = titular(conta);
        var existentes = db.sql("select empresa,cargo from candidatura where titular=?")
            .param(dono).query(Nova.class).list();
        if (existentes.stream().anyMatch(v -> normalizar(v.empresa()).equals(normalizar(vaga.empresa()))
                && normalizar(v.cargo()).equals(normalizar(vaga.cargo()))))
            throw new ResponseStatusException(CONFLICT);
        UUID id = UUID.randomUUID();
        db.sql("""
            insert into candidatura(id,titular,id_vaga,empresa,cargo,disponibilidade,status,inscrito)
            values(?,?,?,?,?,'V00','C00',false)
            """).params(id,dono,id.toString(),vaga.empresa().strip(),vaga.cargo().strip()).update();
        return id;
    }

    @PostMapping("/{id}/confirmacao")
    @ResponseStatus(NO_CONTENT)
    @Transactional(rollbackFor=Exception.class)
    public void confirmar(@AuthenticationPrincipal OidcUser conta, @PathVariable UUID id,
                          @Valid @RequestBody Confirmacao pedido) throws Exception {
        String dono = titular(conta);
        int atualizadas = db.sql("""
            update candidatura set inscrito=true, status='C01', versao=versao+1
            where titular=? and id=? and versao=? and status='C00' and inscrito=false
            and disponibilidade in ('V00','V01') and id_vaga is not null and dados_origem is null
            """).params(dono,id,pedido.versao()).update();
        if (atualizadas!=1) throw new ResponseStatusException(CONFLICT);
        String vaga = db.sql("select id_vaga from candidatura where titular=? and id=?")
            .params(dono,id).query(String.class).single();
        String evento = UUID.randomUUID().toString();
        var linha = List.of(vaga,Instant.now().toString(),"E08","Candidatura realizada","Usuário",
            "","","Confirmada",evento,"ATIVO","","Aguardar retorno");
        db.sql("insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values(?,?,?,'E08',?,1)")
            .params(dono,evento,vaga,json.writeValueAsString(linha)).update();
    }

    @GetMapping("/{id}/historico")
    public List<Evento> historico(@AuthenticationPrincipal OidcUser conta, @PathVariable UUID id) {
        return db.sql("""
            select e.dados_origem from evento e
            join candidatura c on c.titular=e.titular and c.id_vaga=e.id_vaga
            join conta_google g on g.titular=c.titular
            where g.google_sub=? and c.id=? order by e.ordem,e.id_evento
            """).params(conta.getSubject(),id).query((rs,i) -> {
                try {
                    var r=json.readTree(rs.getString(1));
                    return new Evento(r.path(1).asText(),r.path(2).asText(),r.path(3).asText(),r.path(9).asText());
                } catch (java.io.IOException ex) {
                    throw new IllegalStateException("Histórico inválido");
                }
            }).list();
    }
}
