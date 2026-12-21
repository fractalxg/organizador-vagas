package br.vagas;

import java.time.Instant;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Profile({"google","desktop"})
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
    record Evento(String data,String codigo,String descricao,String situacao,String evidencia) {}
    record Confirmacao(@NotNull @PositiveOrZero Long versao) {}

    private String titular(Authentication conta) {
        return db.sql("select titular from conta_google where google_sub=? for update")
            .param(conta.getName()).query(String.class).optional()
            .orElseThrow(() -> new ResponseStatusException(FORBIDDEN));
    }

    private static String normalizar(String texto) {
        return texto.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    @PostMapping
    @ResponseStatus(CREATED)
    @Transactional
    public UUID cadastrar(Authentication conta, @Valid @RequestBody Nova vaga) {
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
    public void confirmar(Authentication conta, @PathVariable UUID id,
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
        int ordem = db.sql("select coalesce(max(ordem),0)+1 from evento where titular=? and id_vaga=?")
            .params(dono,vaga).query(Integer.class).single();
        var linha = List.of(vaga,Instant.now().toString(),"E08","Candidatura realizada","Usuário",
            "","","Confirmada",evento,"ATIVO","","Aguardar retorno");
        db.sql("insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values(?,?,?,'E08',?,?)")
            .params(dono,evento,vaga,json.writeValueAsString(linha),ordem).update();
    }

    record Registro(@NotNull @PositiveOrZero Long versao,
                    @NotNull @Pattern(regexp="E0[4-8]") String codigo,
                    @NotBlank @Size(max=2000) String descricao,
                    @NotNull @Size(max=4000) String evidencia) {}
    record Estado(String vaga,String processo,String disponibilidade,boolean inscrito) {}

    @PostMapping("/{id}/eventos")
    @ResponseStatus(NO_CONTENT)
    @Transactional(rollbackFor=Exception.class)
    public void registrar(Authentication conta, @PathVariable UUID id,
                          @Valid @RequestBody Registro pedido) throws Exception {
        String dono = titular(conta);
        Estado atual = db.sql("""
            select id_vaga as vaga,status as processo,disponibilidade,coalesce(inscrito,false) as inscrito
            from candidatura where titular=? and id=? and versao=? and id_vaga is not null for update
            """).params(dono,id,pedido.versao()).query(Estado.class).optional()
            .orElseThrow(() -> new ResponseStatusException(CONFLICT));
        String codigo = pedido.codigo();
        String descricao = pedido.descricao().strip();
        String evidencia = pedido.evidencia().strip();
        String status = atual.processo();
        String disponibilidade = atual.disponibilidade();
        if (Set.of("E04","E05","E06").contains(codigo)) {
            if (!atual.inscrito() || !Set.of("C01","C02","C03","C04","C05","C09","C11").contains(status))
                throw new ResponseStatusException(CONFLICT);
            if (codigo.equals("E04")) {
                if (Set.of("C03","C11").contains(status)) throw new ResponseStatusException(CONFLICT);
                status = "C05";
            } else {
                if (evidencia.isBlank()) throw new ResponseStatusException(BAD_REQUEST);
                status = codigo.equals("E05") ? "C06" : "C07";
            }
        } else if (codigo.equals("E07")) {
            if ("V02".equals(disponibilidade)) throw new ResponseStatusException(CONFLICT);
            disponibilidade = "V02";
        }

        int ordem = 1;
        var anteriores = db.sql("select ordem,dados_origem from evento where titular=? and id_vaga=?")
            .params(dono,atual.vaga()).query().listOfRows();
        for (var anterior : anteriores) {
            if (anterior.get("ordem") instanceof Number n) ordem = Math.max(ordem,n.intValue()+1);
            var r = json.readTree(anterior.get("dados_origem").toString());
            if (codigo.equals(r.path(2).asText()) && descricao.equals(r.path(3).asText().strip())
                && evidencia.equals(r.path(5).asText().strip())) throw new ResponseStatusException(CONFLICT);
        }
        int mudou = db.sql("""
            update candidatura set status=?, disponibilidade=?, versao=versao+1
            where titular=? and id=? and versao=?
            """).params(status,disponibilidade,dono,id,pedido.versao()).update();
        if (mudou!=1) throw new ResponseStatusException(CONFLICT);
        String evento=UUID.randomUUID().toString();
        var linha=List.of(atual.vaga(),Instant.now().toString(),codigo,descricao,"Usuário",
            evidencia,"","",evento,"ATIVO","","");
        db.sql("insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values(?,?,?,?,?,?)")
            .params(dono,evento,atual.vaga(),codigo,json.writeValueAsString(linha),ordem).update();
    }

    @GetMapping("/{id}/historico")
    public List<Evento> historico(Authentication conta, @PathVariable UUID id) {
        return db.sql("""
            select e.dados_origem from evento e
            join candidatura c on c.titular=e.titular and c.id_vaga=e.id_vaga
            join conta_google g on g.titular=c.titular
            where g.google_sub=? and c.id=? order by e.ordem,e.id_evento
            """).params(conta.getName(),id).query((rs,i) -> {
                try {
                    var r=json.readTree(rs.getString(1));
                    return new Evento(r.path(1).asText(),r.path(2).asText(),r.path(3).asText(),r.path(9).asText(),r.path(5).asText());
                } catch (java.io.IOException ex) {
                    throw new IllegalStateException("Histórico inválido");
                }
            }).list();
    }
}
