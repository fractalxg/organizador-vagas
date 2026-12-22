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

    record Alteracao() {}
    private final org.springframework.context.ApplicationEventPublisher eventos;

    VagasWeb(JdbcClient db, ObjectMapper json, org.springframework.context.ApplicationEventPublisher eventos) {
        this.eventos=eventos;
        this.db = db;
        this.json = json;
    }

    record Nova(@NotBlank @Size(max=500) String empresa, @NotBlank @Size(max=500) String cargo) {}
    record Evento(String id,String data,String codigo,String descricao,String situacao,String evidencia,String conclusao,String fonte,String prazo,String acao,String auditoria) {}
    record Confirmacao(@NotNull @PositiveOrZero Long versao) {}

    private String titular(Authentication conta) {
        eventos.publishEvent(new Alteracao());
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
            insert into candidatura(id,titular,id_vaga,empresa,cargo,disponibilidade,status,inscrito,criada_local)
            values(?,?,?,?,?,'V00','C00',false,?)
            """).params(id,dono,id.toString(),vaga.empresa().strip(),vaga.cargo().strip(),Instant.now().toString()).update();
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
            where titular=? and id=? and not arquivada and versao=? and status='C00' and inscrito=false
            and disponibilidade in ('V00','V01') and id_vaga is not null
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
                    @NotNull @Pattern(regexp="E(0[1-9]|10)") String codigo,
                    @NotBlank @Size(max=2000) String descricao,
                    @NotNull @Size(max=40000) String evidencia,
                    @Size(max=3) String destino,@Size(max=10) String prazo,@Size(max=500) String acao) {}
    record Estado(String vaga,String processo,String disponibilidade,boolean inscrito,String origem) {}
    private static void validar(boolean ok){if(!ok)throw new ResponseStatusException(BAD_REQUEST);}
    private static void permitir(boolean ok){if(!ok)throw new ResponseStatusException(CONFLICT);}
    private static final Set<String> finais=Set.of("C06","C07","C08","C10","C12");

    @PostMapping(value="/{id}/eventos",consumes="application/json")
    @ResponseStatus(NO_CONTENT)
    @Transactional(rollbackFor=Exception.class)
    public void registrar(Authentication conta,@PathVariable UUID id,@Valid @RequestBody Registro pedido) throws Exception {
        gravar(conta,id,pedido,List.of());
    }

    @PostMapping(value="/{id}/eventos",consumes="multipart/form-data")
    @ResponseStatus(NO_CONTENT)
    @Transactional(rollbackFor=Exception.class)
    public void evidencias(Authentication conta,@PathVariable UUID id,@Valid @RequestPart Registro pedido,
            @RequestPart List<org.springframework.web.multipart.MultipartFile> arquivos) throws Exception {
        gravar(conta,id,pedido,arquivos);
    }

    private void gravar(Authentication conta,UUID id,Registro pedido,List<org.springframework.web.multipart.MultipartFile> arquivos) throws Exception {
        String dono=titular(conta);
        Estado atual=db.sql("""
            select id_vaga as vaga,status as processo,disponibilidade,coalesce(inscrito,false) as inscrito,dados_origem as origem
            from candidatura where titular=? and id=? and not arquivada and versao=? and id_vaga is not null for update
            """).params(dono,id,pedido.versao()).query(Estado.class).optional()
            .orElseThrow(()->new ResponseStatusException(CONFLICT));
        String codigo=pedido.codigo(),desc=pedido.descricao().strip(),alvo=Objects.toString(pedido.destino(),"");
        String status=atual.processo(),disp=atual.disponibilidade();
        String prazo=Objects.toString(pedido.prazo(),""),acao=Objects.toString(pedido.acao(),"").strip();
        validar(prazo.isEmpty()||prazo.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")&&Analises.data(prazo)!=null);
        var links=pedido.evidencia().lines().map(String::strip).filter(x->!x.isEmpty()).distinct().toList();
        validar(links.size()<=10&&links.stream().allMatch(x->x.length()<=4000&&x.matches("(?i)https?://[^\\s]+")));
        String prova=String.join("\n",links);
        validar(arquivos.size()<=5&&arquivos.stream().mapToLong(a->a.getSize()).sum()<=10485760);
        for(var a:arquivos)validar(!a.isEmpty()&&a.getSize()<=5242880&&a.getOriginalFilename()!=null
            &&a.getOriginalFilename().matches("(?i)[^/\\\\\\p{Cntrl}]{1,190}\\.(pdf|png|jpe?g|txt|gif|webp)"));
        validar(!desc.matches("(?s)^\\[C1[012]\\].*"));
        permitir(atual.inscrito()||Set.of("E07","E08","E10").contains(codigo));
        if(finais.contains(status))permitir(!Set.of("E02","E03","E04").contains(codigo));
        if(!alvo.isEmpty()||Set.of("E05","E06","E10").contains(codigo))validar(!links.isEmpty()||!arquivos.isEmpty());
        boolean encerramento=codigo.equals("E07")&&alvo.equals("C10");
        if(!alvo.isEmpty()){
            validar(atual.inscrito()&&(encerramento||codigo.equals("E03")&&alvo.equals("C11")
                ||codigo.equals("E10")&&Set.of("C10","C12").contains(alvo)));
            if(alvo.equals("C10"))permitir(!Set.of("C06","C07","C08","C12").contains(status));
            if(!encerramento)desc="["+alvo+"] "+desc;
        }
        int ordem=1;
        boolean entrevista=json.readTree(Objects.toString(atual.origem(),"[]")).path(7).asText().equals("SIM");
        var abertas=new LinkedHashSet<String>();
        var concluidas=new HashSet<String>();
        for(var linha:db.sql("select ordem,dados_origem from evento where titular=? and id_vaga=? order by ordem")
                .params(dono,atual.vaga()).query().listOfRows()){
            if(linha.get("ordem") instanceof Number n)ordem=Math.max(ordem,n.intValue()+1);
            var e=json.readTree(linha.get("dados_origem").toString());
            String cod=e.path(2).asText(),texto=e.path(3).asText().strip();
            permitir(!arquivos.isEmpty()||!cod.equals(codigo)||!desc.equals(texto)||!prova.equals(e.path(5).asText().strip()));
            if("EXCLUÍDO".equals(e.path(9).asText()))continue;
            if(cod.equals("E04"))entrevista=true;
            if(cod.equals("E03"))concluidas.add(normalizar(texto));
            if(cod.equals("E02")&&!"Confirmada".equals(e.path(7).asText()))abertas.add(normalizar(texto));
            if(cod.equals("E03")&&"Confirmada".equals(e.path(7).asText()))abertas.remove(normalizar(texto));
        }
        if(alvo.equals("C11"))permitir(entrevista||status.equals("C05"));
        switch(codigo){
            case "E01"->{if(Set.of("C01","C09").contains(status))status="C02";}
            case "E02"->{if(!status.equals("C11"))status="C03";}
            case "E03"->{if(alvo.isEmpty()){
                permitir(abertas.isEmpty()?!concluidas.contains(normalizar(desc)):abertas.contains(normalizar(desc)));
                if(status.equals("C03")&&abertas.size()<=1)status="C04";
            }}
            case "E04"->{if(abertas.isEmpty()&&!status.equals("C11"))status="C05";}
            case "E05"->status="C06";
            case "E06"->status="C07";
            case "E07"->disp="V02";
        }
        if(!alvo.isEmpty())status=alvo;
        if(status.equals("C10")){prazo="";acao="";}
        if(alvo.equals("C11")&&acao.isEmpty())acao="Aguardar avaliação";
        if(alvo.equals("C12")&&acao.isEmpty())acao="Aguardar possível reaproveitamento";
        var campos=ficha(conta,id).campos();
        if(!finais.contains(atual.processo())||!alvo.isEmpty()||Set.of("E05","E06").contains(codigo)){
            var novos=new Campos(campos.link(),campos.descricao(),campos.observacoes(),
                acao.isEmpty()&&!finais.contains(status)?campos.acao():acao,
                prazo.isEmpty()&&alvo.isEmpty()?campos.prazo():prazo);
            db.sql("update candidatura set detalhes=? where id=?").params(json.writeValueAsString(novos),id).update();
        }
        db.sql("update candidatura set status=?,disponibilidade=?,versao=versao+1 where id=?").params(status,disp,id).update();
        String evento=UUID.randomUUID().toString(),agora=Instant.now().toString();
        String conclusao=codigo.equals("E02")?"Não confirmada":codigo.equals("E03")?"Confirmada":"Não se aplica";
        inserir(dono,ordem,List.of(atual.vaga(),agora,codigo,desc,"Usuário",prova,prazo,conclusao,evento,"ATIVO","",acao));
        if(encerramento)inserir(dono,ordem+1,List.of(atual.vaga(),agora,"E10","[C10] "+desc,"Usuário",prova,"","Não se aplica",
            UUID.randomUUID().toString(),"ATIVO",json.writeValueAsString(List.of(Map.of("origemEventoId",evento,"statusAnterior",atual.processo(),"statusNovo","C10"))),""));
        for(var a:arquivos)db.sql("insert into anexo(id,vaga,nome,conteudo,evento) values(?,?,?,?,?)")
            .params(UUID.randomUUID(),id,a.getOriginalFilename(),a.getBytes(),evento).update();
    }

    private void inserir(String dono,int ordem,List<String> linha) throws Exception {
        db.sql("insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values(?,?,?,?,?,?)")
            .params(dono,linha.get(8),linha.get(0),linha.get(2),json.writeValueAsString(linha),ordem).update();
    }

    @GetMapping("/{id}/historico")
    public List<Evento> historico(Authentication conta, @PathVariable UUID id) {
        return db.sql("""
            select e.dados_origem,e.id_evento from evento e
            join candidatura c on c.titular=e.titular and c.id_vaga=e.id_vaga
            join conta_google g on g.titular=c.titular
            where g.google_sub=? and c.id=? order by e.ordem,e.id_evento
            """).params(conta.getName(),id).query((rs,i) -> {
                try {
                    var r=json.readTree(rs.getString(1));
                    return new Evento(rs.getString(2),r.path(1).asText(),r.path(2).asText(),r.path(3).asText(),r.path(9).asText(),r.path(5).asText(),r.path(7).asText(),r.path(4).asText(),r.path(6).asText(),r.path(11).asText(),r.path(10).asText());
                } catch (java.io.IOException ex) {
                    throw new IllegalStateException("Histórico inválido");
                }
            }).list();
    }
    record Campos(@NotNull @Size(max=4000) String link, @NotNull @Size(max=20000) String descricao,
                  @NotNull @Size(max=10000) String observacoes, @NotNull @Size(max=500) String acao,
                  @NotNull @Size(max=100) String prazo) {}
    record Edicao(@NotNull @Valid Nova vaga, @NotNull @Valid Campos campos,
                  @NotNull @PositiveOrZero Long versao) {}
    record Arquivo(UUID id,String nome,String evento,String drive) {}
    record Ajuste(@NotBlank @Size(max=255) String evento, @NotBlank @Size(max=2000) String descricao,
                  @NotNull @PositiveOrZero Long versao) {}
    record Revisao(String evento,String descricao,String data) {}
    record Ficha(Campos campos, List<Arquivo> arquivos, List<Revisao> revisoes, long versao) {}

    @GetMapping("/{id}/ficha")
    public Ficha ficha(Authentication conta,@PathVariable UUID id) throws Exception {
        var registro=db.sql("""
            select c.dados_origem,c.detalhes,c.versao from candidatura c
            join conta_google g on g.titular=c.titular where c.id=? and g.google_sub=?
            """).params(id,conta.getName()).query((r,i)->new String[]{r.getString(1),r.getString(2),r.getString(3)})
            .optional().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        var linha=json.readTree(registro[0]==null?"[]":registro[0]);
        Campos campos=registro[1]!=null ? json.readValue(registro[1],Campos.class) :
            new Campos(linha.path(11).asText(),linha.path(21).asText(),linha.path(12).asText(),
                linha.path(20).asText(),linha.path(19).asText());
        return new Ficha(campos,
            db.sql("select id,nome,evento,drive from anexo where vaga=? order by nome").param(id).query(Arquivo.class).list(),
            db.sql("select evento,descricao,data from correcao where vaga=? order by versao")
                .param(id).query(Revisao.class).list(),Long.parseLong(registro[2]));
    }

    private String reservar(Authentication conta, UUID id, long versao) {
        String dono=titular(conta);
        if (db.sql("update candidatura set versao=versao+1 where id=? and titular=? and not arquivada and versao=?")
            .params(id,dono,versao).update()!=1) throw new ResponseStatusException(CONFLICT);
        return dono;
    }

    @PostMapping("/{id}/ficha")
    @Transactional(rollbackFor=Exception.class)
    @ResponseStatus(NO_CONTENT)
    public void editar(Authentication conta,@PathVariable UUID id,@Valid @RequestBody Edicao e) throws Exception {
        String dono=reservar(conta,id,e.versao());
        String empresa=e.vaga().empresa().strip(), cargo=e.vaga().cargo().strip();
        var outras=db.sql("select empresa,cargo from candidatura where titular=? and id<>?")
            .params(dono,id).query(Nova.class).list();
        if (outras.stream().anyMatch(v->normalizar(v.empresa()).equals(normalizar(empresa))
            && normalizar(v.cargo()).equals(normalizar(cargo)))) throw new ResponseStatusException(CONFLICT);
        Campos campos=e.campos();
        if (!campos.prazo().isBlank()) {
            try {
                if (campos.prazo().contains("/"))
                    java.time.LocalDate.parse(campos.prazo(),java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu")
                        .withResolverStyle(java.time.format.ResolverStyle.STRICT));
                else java.time.LocalDate.parse(campos.prazo());
            } catch (java.time.DateTimeException erro) { throw new ResponseStatusException(BAD_REQUEST); }
        }
        if (!campos.link().isBlank() && !campos.link().matches("(?i)https?://\\S+"))
            throw new ResponseStatusException(BAD_REQUEST);
        db.sql("update candidatura set empresa=?,cargo=?,detalhes=? where id=? and titular=?")
            .params(empresa,cargo,json.writeValueAsString(campos),id,dono).update();
    }

    @PostMapping("/{id}/correcoes")
    @Transactional
    @ResponseStatus(NO_CONTENT)
    public void corrigir(Authentication conta,@PathVariable UUID id,@Valid @RequestBody Ajuste ajuste) {
        String dono=reservar(conta,id,ajuste.versao());
        int gravados=db.sql("""
            insert into correcao(vaga,versao,evento,descricao,data)
            select c.id,c.versao,e.id_evento,?,? from evento e join candidatura c
            on c.titular=e.titular and c.id_vaga=e.id_vaga
            where c.id=? and c.titular=? and e.id_evento=?
            """).params(ajuste.descricao().strip(),Instant.now().toString(),id,dono,ajuste.evento()).update();
        if (gravados!=1) throw new ResponseStatusException(NOT_FOUND);
    }

    @PostMapping("/{id}/anexos")
    @Transactional(rollbackFor=Exception.class)
    @ResponseStatus(NO_CONTENT)
    public void anexar(Authentication conta,@PathVariable UUID id,@RequestParam long versao,
                       @RequestParam org.springframework.web.multipart.MultipartFile arquivo) throws Exception {
        gravar(conta,id,new Registro(versao,"E08","Evidência anexada","","","",""),List.of(arquivo));
    }

    @PostMapping("/{id}/anexos/{anexo}/sincronizar")
    @Transactional(rollbackFor=Exception.class)
    @ResponseStatus(NO_CONTENT)
    public void vincularAntigo(Authentication conta,@PathVariable UUID id,@PathVariable UUID anexo,@RequestParam long versao) throws Exception {
        String dono=reservar(conta,id,versao);
        String chave=db.sql("select id_vaga from candidatura where id=?").param(id).query(String.class).single();
        String ev=UUID.randomUUID().toString();
        permitir(db.sql("update anexo set evento=? where vaga=? and id=? and evento is null and octet_length(conteudo)<=5242880")
            .params(ev,id,anexo).update()==1);
        int ordem=db.sql("select coalesce(max(ordem),0)+1 from evento where titular=? and id_vaga=?")
            .params(dono,chave).query(Integer.class).single();
        inserir(dono,ordem,List.of(chave,Instant.now().toString(),"E08","Evidência anexada","Usuário","","","Não se aplica",ev,"ATIVO","",""));
    }

    @GetMapping("/{id}/anexos/{anexo}")
    public org.springframework.http.ResponseEntity<byte[]> baixar(Authentication conta,@PathVariable UUID id,
                                                                   @PathVariable UUID anexo) {
        return db.sql("""
            select a.nome,a.conteudo from anexo a join candidatura c on a.vaga=c.id
            join conta_google g on g.titular=c.titular where g.google_sub=? and c.id=? and a.id=?
            """).params(conta.getName(),id,anexo).query((r,i)->org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition",org.springframework.http.ContentDisposition.attachment()
                    .filename(r.getString(1),java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .body(r.getBytes(2))).optional().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
}
