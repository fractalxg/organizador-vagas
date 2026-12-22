package br.vagas;

import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
class Importacoes {
    record Lote(List<List<String>> vagas, List<List<String>> eventos) {}
    record Relatorio(int vagas, int eventos, int novos, boolean confirmado) {}

    private final JdbcClient db;
    private final ObjectMapper json;

    Importacoes(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @PostMapping("/api/v1/importacoes")
    @Transactional(rollbackFor = Exception.class)
    public Relatorio importar(@AuthenticationPrincipal Jwt jwt, @RequestBody Lote lote,
                               @RequestParam(defaultValue="false") boolean confirmar) throws Exception {
        return carregar(jwt.getSubject(), lote, confirmar);
    }

    @Transactional(rollbackFor = Exception.class)
    public Relatorio carregar(String dono, Lote lote, boolean confirmar) throws Exception {
        if (dono == null || dono.isBlank()) throw new ResponseStatusException(FORBIDDEN);
        if (lote.vagas()==null || lote.eventos()==null || lote.vagas().isEmpty())
            throw new ResponseStatusException(BAD_REQUEST);
        Set<String> vagas = new HashSet<>(), eventos = new HashSet<>();
        int novos = 0;
        for (var r : lote.vagas()) {
            validar(r,22,13,vagas);
            if (r.get(0).isBlank() || r.get(1).isBlank() || r.get(0).length()>500 || r.get(1).length()>500
                || !Set.of("SIM","NÃO").contains(r.get(3)) || !r.get(14).matches("V0[012]")
                || !r.get(15).matches("C(0[0-9]|1[0-2])")) throw new ResponseStatusException(BAD_REQUEST);
            String origem = json.writeValueAsString(r);
            var anterior = db.sql("select dados_origem, versao from candidatura where titular=? and id_vaga=?")
                .params(dono,r.get(13)).query((rs,i) -> rs.getLong(2)==0 && origem.equals(rs.getString(1))).optional();
            if (anterior.isPresent()) {
                if (!anterior.get()) throw new ResponseStatusException(CONFLICT);
                continue;
            }
            novos++;
            if (confirmar) db.sql("""
                insert into candidatura(id,titular,empresa,cargo,status,id_vaga,disponibilidade,inscrito,dados_origem)
                values(?,?,?,?,?,?,?,?,?)
                """).params(UUID.randomUUID(),dono,r.get(0),r.get(1),r.get(15),r.get(13),r.get(14),
                    r.get(3).equals("SIM"),origem).update();
        }
        int ordem = 0;
        for (var r : lote.eventos()) {
            ordem++;
            validar(r,12,8,eventos);
            if (!vagas.contains(r.get(0)) || !r.get(2).matches("E(0[1-9]|10)"))
                throw new ResponseStatusException(BAD_REQUEST);
            String origem = json.writeValueAsString(r);
            var anterior = db.sql("select dados_origem from evento where titular=? and id_evento=?")
                .params(dono,r.get(8)).query(String.class).optional();
            if (anterior.isPresent()) {
                if (!origem.equals(anterior.get())) throw new ResponseStatusException(CONFLICT);
                continue;
            }
            novos++;
            if (confirmar) db.sql("""
                insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values(?,?,?,?,?,?)
                """).params(dono,r.get(8),r.get(0),r.get(2),origem,ordem).update();
        }
        return new Relatorio(vagas.size(),eventos.size(),novos,confirmar);
    }

    private void validar(List<String> linha, int tamanho, int coluna, Set<String> ids) {
        if (linha==null || linha.size()!=tamanho || linha.stream().anyMatch(Objects::isNull))
            throw new ResponseStatusException(BAD_REQUEST);
        String id = linha.get(coluna);
        if (id.isBlank() || !id.equals(id.strip()) || id.length()>255 || !ids.add(id))
            throw new ResponseStatusException(BAD_REQUEST);
    }

    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    @ResponseStatus(CONFLICT)
    void concorrencia() {}
}
