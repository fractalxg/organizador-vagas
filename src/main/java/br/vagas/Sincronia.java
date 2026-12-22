package br.vagas;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Profile("desktop")
@RestController
@RequestMapping("/painel/sheets")
class Sincronia {
    record Grupo(List<String> vaga,List<List<String>> eventos) {}
    record Local(UUID id,long versao,Grupo base,Grupo atual) {}
    record Mudanca(String chave,String direcao,Grupo pc,Grupo google) {}
    record Plano(String alvo,Importacoes.Lote remoto,Map<String,Local> locais,List<Mudanca> itens) {}
    record Revisao(UUID numero,Instant expira,Plano plano) {}
    record Pedido(UUID numero,List<String> selecionados) {}
    private final JdbcClient db;
    private final ObjectMapper json;
    private final Sheets sheets;

    Sincronia(JdbcClient db,ObjectMapper json,Sheets sheets){
        this.db=db;
        this.json=json;
        this.sheets=sheets;
    }

    private static void exigir(boolean ok){
        if(!ok)throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
    }

    static Map<String,Grupo> agrupar(Importacoes.Lote lote){
        var out=new LinkedHashMap<String,Grupo>();
        for(var r:lote.vagas()){
            if(r.stream().allMatch(String::isBlank))continue;
            exigir(r.size()==22&&!r.get(13).isBlank()&&!r.get(0).isBlank()&&!r.get(1).isBlank()
                &&r.get(0).length()<=500&&r.get(1).length()<=500&&r.get(13).length()<=255
                &&Set.of("SIM","NÃO").contains(r.get(3))&&r.get(14).matches("V0[012]")&&r.get(15).matches("C(0[0-9]|1[0-2])"));
            exigir(out.put(r.get(13),new Grupo(r,new ArrayList<>()))==null);
        }
        Set<String> ids=new HashSet<>();
        for(var r:lote.eventos()){
            if(r.stream().allMatch(String::isBlank))continue;
            exigir(r.size()==12&&out.containsKey(r.get(0))&&!r.get(8).isBlank()&&r.get(8).length()<=255
                &&ids.add(r.get(8))&&r.get(2).matches("E(0[1-9]|10)"));
            out.get(r.get(0)).eventos().add(r);
        }
        return out;
    }

    private List<String> ler(String raw) throws Exception {
        return new ArrayList<>(Arrays.asList(json.readValue(raw,String[].class)));
    }

    private static String data(String iso){
        return DateTimeFormatter.ofPattern("dd/MM/uuuu, HH:mm:ss").withZone(ZoneId.of("America/Sao_Paulo"))
            .format(Instant.parse(iso));
    }

    private Map<String,Local> locais() throws Exception {
        var locais=new TreeMap<String,Local>();
        var eventos=new HashMap<String,List<List<String>>>();
        for(var linha:db.sql("select dados_origem from evento where titular='local' order by ordem,id_evento")
            .query(String.class).list()){
            var e=ler(linha);
            eventos.computeIfAbsent(e.get(0),k->new ArrayList<>()).add(e);
        }
        for(var v:db.sql("""
            select c.*,s.origem as sincronizado from candidatura c left join sincronia s on c.id=s.vaga
            where c.titular='local' order by c.id_vaga
            """).query().listOfRows()){
            String chave=(String)v.get("id_vaga");
            exigir(chave!=null);
            var lista=eventos.getOrDefault(chave,List.of());
            Grupo base=null;
            if(v.get("sincronizado")!=null)base=json.readValue((String)v.get("sincronizado"),Grupo.class);
            else if(v.get("dados_origem")!=null)base=new Grupo(ler((String)v.get("dados_origem")),
                lista.stream().filter(e->!e.get(1).contains("T")).toList());
            var r=base==null?new ArrayList<>(Collections.nCopies(22,"")):new ArrayList<>(base.vaga());
            if(base==null){
                if(v.get("criada_local")!=null)r.set(2,data((String)v.get("criada_local")));
                for(int i:new int[]{5,7,9})r.set(i,"NÃO");
                r.set(13,chave);r.set(17,"Trilha");r.set(20,"Avaliar candidatura");
            }
            r.set(0,(String)v.get("empresa"));r.set(1,(String)v.get("cargo"));
            r.set(3,Boolean.TRUE.equals(v.get("inscrito"))?"SIM":"NÃO");
            r.set(14,(String)v.get("disponibilidade"));r.set(15,(String)v.get("status"));
            if(v.get("resumo_revisado")!=null){
                var resumo=ler((String)v.get("resumo_revisado"));
                for(int j:new int[]{5,6,7,8,9,10,16,17,18})r.set(j,Set.of(6,8,10,16).contains(j)&&resumo.get(j).contains("T")?data(resumo.get(j)):resumo.get(j));
            }
            var novos=new ArrayList<List<String>>();
            for(var e:lista){
                if(e.get(1).contains("T")){
                    var instante=Instant.parse(e.get(1));
                    e.set(1,data(e.get(1)));
                    if("EXCLUÍDO".equals(e.get(9))){novos.add(e);continue;}
                    if(v.get("resumo_revisado")!=null){
                        var revisado=ler((String)v.get("resumo_revisado")).get(16);
                        if(revisado.contains("T")&&!instante.isAfter(Instant.parse(revisado))){
                            if(e.get(2).equals("E08")&&e.get(3).equals("Candidatura realizada")&&r.get(4).isBlank())r.set(4,e.get(1));
                            novos.add(e);continue;
                        }
                    }
                    if(base==null||base.eventos().stream().noneMatch(a->a.get(8).equals(e.get(8)))){
                        r.set(16,e.get(1));r.set(17,"Trilha");r.set(18,e.get(5));
                        if(e.get(2).equals("E08")&&e.get(3).equals("Candidatura realizada")&&r.get(3).equals("SIM")){
                            if(r.get(4).isBlank())r.set(4,e.get(1));
                            r.set(20,"Aguardar retorno");
                        }
                        if(Set.of("E01","E02","E04","E05","E06","E09").contains(e.get(2))){
                            marcar(r,5,e);if(e.get(2).equals("E04"))marcar(r,7,e);
                            if(e.get(2).equals("E05"))marcar(r,9,e);
                        }
                    }
                }
                novos.add(e);
            }
            if(v.get("detalhes")!=null){
                var d=json.readValue((String)v.get("detalhes"),VagasWeb.Campos.class);
                r.set(11,d.link());r.set(12,d.observacoes());r.set(19,d.prazo());r.set(20,d.acao());r.set(21,d.descricao());
            }
            locais.put(chave,new Local((UUID)v.get("id"),((Number)v.get("versao")).longValue(),base,new Grupo(r,novos)));
        }
        return locais;
    }
    private static void marcar(List<String> r,int i,List<String> e){
        r.set(i,"SIM");if(r.get(i+1).isEmpty())r.set(i+1,e.get(1));
    }

    static String direcao(Local l,Grupo g){
        if(l==null)return "receber";
        if(g==null)return l.base()==null?"enviar":"conflito";
        if(l.atual().equals(g))return g.equals(l.base())?"igual":"conciliar";
        if(l.base()==null)return "conflito";
        if(g.equals(l.base()))return "enviar";
        if(!l.atual().equals(l.base()))return "conflito";
        var ids=g.eventos().stream().map(e->e.get(8)).toList();
        return l.base().eventos().stream().allMatch(e->ids.contains(e.get(8)))?"receber":"conflito";
    }

    private static String normal(String s){return s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");}
    private static boolean duplicada(Grupo g,Grupo outra){
        var a=g.vaga();var b=outra.vaga();
        if(a.get(13).equals(b.get(13)))return false;
        return (normal(a.get(0)).equals(normal(b.get(0)))&&normal(a.get(1)).equals(normal(b.get(1))))
            || (!a.get(11).isBlank()&&normal(a.get(11)).equals(normal(b.get(11))));
    }

    private Plano plano(HttpSession session) throws Exception {
        String alvo=sheets.alvo();
        var local=locais();
        var remoto=sheets.ler(session,alvo);
        var grupos=agrupar(remoto);
        var ids=new TreeSet<>(local.keySet());ids.addAll(grupos.keySet());
        var itens=new ArrayList<Mudanca>();
        var ocultas=new HashSet<>(db.sql("select id_vaga from candidatura where titular='local' and arquivada")
            .query(String.class).list());
        ocultas.addAll(db.sql("select c.id_vaga from candidatura c join anexo a on a.vaga=c.id where c.titular='local' and a.evento is not null and a.drive is null")
            .query(String.class).list());
        for(String id:ids){
            if(ocultas.contains(id))continue;
            Local l=local.get(id);Grupo g=grupos.get(id);
            String acao=direcao(l,g);
            if(acao.equals("igual"))continue;
            if(acao.equals("enviar")&&grupos.values().stream().anyMatch(o->duplicada(l.atual(),o)))acao="conflito";
            if(acao.equals("receber")&&local.values().stream().anyMatch(o->duplicada(g,o.atual())))acao="conflito";
            itens.add(new Mudanca(id,acao,l==null?null:l.atual(),g));
        }
        return new Plano(alvo,remoto,local,itens);
    }

    @PostMapping("/previa")
    public Map<String,Object> previa(HttpSession session) throws Exception {
        session.removeAttribute("previa");
        var rev=new Revisao(UUID.randomUUID(),Instant.now().plusSeconds(300),plano(session));
        session.setAttribute("previa",rev);
        return Map.of("numero",rev.numero(),"alvo",rev.plano().alvo(),"itens",rev.plano().itens());
    }

    private void receber(Grupo grupo,UUID id,boolean novo) throws Exception {
        var r=grupo.vaga();
        String raw=json.writeValueAsString(r);
        if(novo)db.sql("""
            insert into candidatura(id,titular,id_vaga,empresa,cargo,inscrito,disponibilidade,status,dados_origem)
            values(?,'local',?,?,?,?,?,?,?)
            """).params(id,r.get(13),r.get(0),r.get(1),r.get(3).equals("SIM"),r.get(14),r.get(15),raw).update();
        else db.sql("""
            update candidatura set empresa=?,cargo=?,inscrito=?,disponibilidade=?,status=?,dados_origem=?,
            resumo_revisado=null,detalhes=null,versao=versao+1 where id=? and titular='local'
            """).params(r.get(0),r.get(1),r.get(3).equals("SIM"),r.get(14),r.get(15),raw,id).update();
        int ordem=0;
        for(var e:grupo.eventos()){
            ordem++;
            var ev=json.writeValueAsString(e);
            int changed=db.sql("""
                update evento set dados_origem=?,codigo=?,ordem=? where titular='local' and id_evento=? and id_vaga=?
                """).params(ev,e.get(2),ordem,e.get(8),r.get(13)).update();
            if(changed==0)db.sql("""
                insert into evento(titular,id_evento,id_vaga,codigo,dados_origem,ordem) values('local',?,?,?,?,?)
                """).params(e.get(8),r.get(13),e.get(2),ev,ordem).update();
        }
    }

    @PostMapping("/aplicar")
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Integer> aplicar(HttpSession session,@RequestBody Pedido pedido) throws Exception {
        var rev=(Revisao)session.getAttribute("previa");
        session.removeAttribute("previa");
        if(rev==null||!rev.numero().equals(pedido.numero())||Instant.now().isAfter(rev.expira()))
            throw new ResponseStatusException(CONFLICT);
        db.sql("select titular from conta_google where google_sub='local' and titular='local' for update")
            .query(String.class).single();
        Plano p=plano(session);
        if(!p.equals(rev.plano()))throw new ResponseStatusException(CONFLICT);
        exigir(pedido.selecionados()!=null&&!pedido.selecionados().isEmpty());
        var selecionados=new HashSet<>(pedido.selecionados());
        return executar(session,p,selecionados);
    }

    @Transactional(rollbackFor=Exception.class)
    public int automatico() throws Exception {
        Plano p=plano(null);
        var seguros=new HashSet<String>();
        for(var m:p.itens())if(!m.direcao().equals("conflito"))seguros.add(m.chave());
        int conflitos=p.itens().size()-seguros.size();
        if(!seguros.isEmpty()){
            db.sql("select titular from conta_google where google_sub='local' and titular='local' for update")
                .query(String.class).single();
            if(!p.equals(plano(null)))throw new ResponseStatusException(CONFLICT);
            sheets.backup(p);
            executar(null,p,seguros);
        }
        return conflitos;
    }

    private Map<String,Integer> executar(HttpSession session,Plano p,Set<String> selecionados) throws Exception {
        int total=selecionados.size();
        var envios=new ArrayList<Map<String,Object>>();
        int linhaV=p.remoto().vagas().size()+2,linhaE=p.remoto().eventos().size()+2;
        var ids=new HashSet<String>();
        for(var e:p.remoto().eventos())ids.add(e.get(8));
        for(var m:p.itens()){
            if(!selecionados.remove(m.chave()))continue;
            exigir(!m.direcao().equals("conflito"));
            Local l=p.locais().get(m.chave());
            UUID id=l==null?UUID.randomUUID():l.id();
            Grupo novo=m.google();
            if(m.direcao().equals("receber"))receber(novo,id,l==null);
            if(m.direcao().equals("enviar")){
                novo=m.pc();
                if(m.google()==null){
                    envios.add(Map.of("range","'Página1'!A"+linhaV++,"values",List.of(novo.vaga())));
                }else{
                    int linha=p.remoto().vagas().indexOf(m.google().vaga())+2;
                    for(int j=0;j<22;j++)if(!novo.vaga().get(j).equals(m.google().vaga().get(j)))
                        envios.add(Map.of("range","'Página1'!"+(char)('A'+j)+linha,
                            "values",List.of(List.of(novo.vaga().get(j)))));
                }
                for(var e:novo.eventos()){
                    if(m.google()!=null&&m.google().eventos().contains(e))continue;
                    if(ids.contains(e.get(8))){
                        var original=m.google()==null?null:m.google().eventos().stream().filter(x->x.get(8).equals(e.get(8))).findFirst().orElse(null);
                        exigir(original!=null && !e.get(10).isBlank());
                        int linha=p.remoto().eventos().indexOf(original)+2;
                        for(int j=0;j<12;j++)if(!original.get(j).equals(e.get(j))){
                            exigir(Set.of(3,5,6,9,10,11).contains(j));
                            envios.add(Map.of("range","'Histórico'!"+(char)('A'+j)+linha,
                                "values",List.of(List.of(e.get(j)))));
                        }
                        continue;
                    }
                    exigir(ids.add(e.get(8)));
                    envios.add(Map.of("range","'Histórico'!A"+linhaE++,"values",List.of(e)));
                }
            }
            if(m.direcao().equals("enviar")||m.direcao().equals("conciliar"))
                db.sql("update candidatura set resumo_revisado=null,dados_origem=? where id=? and resumo_revisado is not null")
                    .params(json.writeValueAsString(novo.vaga()),id).update();
            db.sql("merge into sincronia(vaga,versao,origem) key(vaga) values(?,?,?)")
                .params(id,l==null?0:l.versao()+(m.direcao().equals("receber")?1:0),json.writeValueAsString(novo)).update();
        }
        exigir(selecionados.isEmpty());
        if(!envios.isEmpty())sheets.enviar(session,p.alvo(),envios);
        return Map.of("aplicados",total);
    }
}
