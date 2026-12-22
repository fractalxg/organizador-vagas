package br.vagas;

import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"google","desktop"})
class Analises {
    private final JdbcClient db;
    private final ObjectMapper json;

    Analises(JdbcClient db, ObjectMapper json) {
        this.db=db;
        this.json=json;
    }

    record Prazo(UUID id, LocalDate dia, String acao) {}
    record Resultado(UUID id,LocalDate dia,boolean retorno,boolean entrevista,boolean proposta,LocalDate primeiraResposta,List<String> termos,boolean automatica) {}
    record Resumo(int inscritas,int retornos,int entrevistas,int propostas,int semData,
                  int descricoes,Map<String,Integer> meses,Map<String,Integer> tecnologias,
                  List<Prazo> agenda,int prazosInvalidos,List<Resultado> resultados) {}

    private static final Map<String,Pattern> TERMOS = new LinkedHashMap<>();
    static {
        for (String nome : List.of("Java","Spring Boot","Kotlin","JavaScript","TypeScript","React",
                "Angular","Vue","Node.js","Python","SQL","PostgreSQL","MySQL","MongoDB","AWS",
                "Azure","Docker","Kubernetes","Git","C#",".NET","PHP","Go","Flutter","Android")) {
            TERMOS.put(nome,Pattern.compile("(?<![\\p{L}\\d])"+Pattern.quote(nome)+"(?![\\p{L}\\d])",
                Pattern.CASE_INSENSITIVE));
        }
    }

    static LocalDate data(String texto) {
        if (texto.isBlank()) return null;
        try {
            if (texto.contains("T")) return Instant.parse(texto).atZone(ZoneId.of("America/Sao_Paulo")).toLocalDate();
            String dia=texto.strip().split("[ ,]")[0];
            return dia.contains("/") ? LocalDate.parse(dia,DateTimeFormatter.ofPattern("d/M/uuuu")
                .withResolverStyle(ResolverStyle.STRICT)) : LocalDate.parse(dia);
        } catch (DateTimeException ex) { return null; }
    }

    private static class Sinais {
        boolean retorno, entrevista, proposta, automatica;
        LocalDate inscricao, primeira;
        void resposta(LocalDate dia){
            if(dia!=null&&(primeira==null||dia.isBefore(primeira)))primeira=dia;
        }
        void incluir(JsonNode linha) {
            if ("EXCLUÍDO".equals(linha.path(9).asText())) return;
            String codigo=linha.path(2).asText();
            if(Set.of("E02","E04","E05","E06","E09").contains(codigo))resposta(data(linha.path(1).asText()));
            switch (codigo) {
                case "E01" -> automatica=true;
                case "E04" -> entrevista=true;
                case "E05" -> proposta=true;
                case "E02","E06","E09" -> retorno=true;
                case "E08" -> {
                    if (inscricao==null && "Candidatura realizada".equals(linha.path(3).asText()))
                        inscricao=data(linha.path(1).asText());
                }
            }
        }
    }

    @GetMapping("/painel/analises")
    Resumo analisar(Authentication conta) throws Exception {
        Map<UUID,Sinais> sinais=new HashMap<>();
        var eventos=db.sql("""
            select c.id,e.dados_origem from evento e
            join candidatura c on c.titular=e.titular and c.id_vaga=e.id_vaga
            join conta_google g on g.titular=c.titular
            where not c.arquivada and g.google_sub=? order by e.ordem
            """).param(conta.getName()).query().listOfRows();
        for (var e:eventos) sinais.computeIfAbsent((UUID)e.get("id"),key->new Sinais())
            .incluir(json.readTree((String)e.get("dados_origem")));

        var vagas=db.sql("""
            select c.id,c.inscrito,c.status,coalesce(c.resumo_revisado,c.dados_origem) as dados_origem,c.detalhes from candidatura c
            join conta_google g on g.titular=c.titular where not c.arquivada and g.google_sub=?
            """).param(conta.getName()).query().listOfRows();
        int total=0,retornos=0,entrevistas=0,propostas=0,semData=0,descricoes=0,invalidos=0;
        var meses=new TreeMap<String,Integer>();
        var tecnologias=new TreeMap<String,Integer>();
        var resultados=new ArrayList<Resultado>();
        var agenda=new ArrayList<Prazo>();
        for (var v:vagas) {
            UUID id=(UUID)v.get("id");
            JsonNode r=json.readTree(Objects.toString(v.get("dados_origem"),"[]"));
            JsonNode d=json.readTree(Objects.toString(v.get("detalhes"),"{}"));
            String descricao=d.path("descricao").asText(r.path(21).asText(""));
            var termos=new ArrayList<String>();
            if (!descricao.isBlank()) {
                descricoes++;
                TERMOS.forEach((nome,p)->{ if (p.matcher(descricao).find()){termos.add(nome);tecnologias.merge(nome,1,Integer::sum);} });
            }
            String prazo=d.path("prazo").asText(r.path(19).asText(""));
            LocalDate dia=data(prazo);
            if (dia!=null) agenda.add(new Prazo(id,dia,d.path("acao").asText(r.path(20).asText(""))));
            else if (!prazo.isBlank()) invalidos++;
            if (!Boolean.TRUE.equals(v.get("inscrito")) || "C00".equals(v.get("status"))) continue;
            total++;
            Sinais s=sinais.getOrDefault(id,new Sinais());
            LocalDate inscricao=data(r.path(4).asText(""));
            if (inscricao==null) inscricao=s.inscricao;
            if (inscricao==null) semData++;
            else meses.merge(YearMonth.from(inscricao).toString(),1,Integer::sum);
            String estado=(String)v.get("status");
            boolean entrevista=s.entrevista || "SIM".equals(r.path(7).asText()) || Set.of("C05","C11").contains(estado);
            boolean proposta=s.proposta || "SIM".equals(r.path(9).asText()) || "C06".equals(estado);
            if (entrevista) entrevistas++;
            if (proposta) propostas++;
            boolean retorno=entrevista || proposta || s.retorno || (!s.automatica && "SIM".equals(r.path(5).asText()));
            if(retorno) retornos++;
            for(int i:s.automatica?new int[]{8,10}:new int[]{6,8,10})s.resposta(data(r.path(i).asText("")));
            resultados.add(new Resultado(id,inscricao,retorno,entrevista,proposta,retorno?s.primeira:null,termos,s.automatica));
        }
        agenda.sort(Comparator.comparing(Prazo::dia));
        return new Resumo(total,retornos,entrevistas,propostas,semData,descricoes,meses,tecnologias,agenda,invalidos,resultados);
    }
}
