package br.vagas;

import java.util.*;
import java.time.LocalDate;
import com.fasterxml.jackson.databind.*;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@Profile({"google","desktop"})
@RestController
class Painel {
    private final JdbcClient db;

    private final ObjectMapper json;
    Painel(JdbcClient db,ObjectMapper json) {
        this.json=json;
        this.db = db;
    }

    @Bean
    @Order(1)
    @Profile("!desktop")
    SecurityFilterChain navegador(HttpSecurity http) throws Exception {
        return http.securityMatcher("/", "/index.html", "/painel/**", "/oauth2/**", "/login/**", "/logout")
            .authorizeHttpRequests(a -> a.requestMatchers("/painel/**").authenticated()
                .anyRequest().permitAll())
            .oauth2Login(o -> o.defaultSuccessUrl("/", true).failureUrl("/?erro=login"))
            .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(
                (req,res,ex) -> res.setStatus(401), req -> req.getRequestURI().startsWith("/painel/")))
            .logout(l -> l.logoutSuccessUrl("/"))
            .build();
    }

    record Item(java.util.UUID id, long versao, String empresa, String cargo, String status, String disponibilidade, Boolean inscrito, boolean local,
                LocalDate cadastro, LocalDate inscricao, LocalDate atualizacao, LocalDate prazo,boolean entrevista,String chave,String criadoEm,String atualizadoEm,String fonte,String evidencia) {}
    record Dados(String email, boolean vinculada, List<Item> vagas, String csrf) {}

    @GetMapping("/painel/dados")
    Dados dados(Authentication conta, CsrfToken csrf) throws Exception {
        var titular = db.sql("select titular from conta_google where google_sub=?")
            .param(conta.getName()).query(String.class).optional();
        var vagas=new ArrayList<Item>();
        if(titular.isPresent()){
            var inscricoes=new HashMap<String,LocalDate>();
            var recentes=new HashMap<String,LocalDate>();
            for(String raw:db.sql("select dados_origem from evento where titular=? order by ordem")
                    .param(titular.get()).query(String.class).list()){
                var e=json.readTree(raw);
                if("EXCLUÍDO".equals(e.path(9).asText()))continue;
                String k=e.path(0).asText();
                var dia=Analises.data(e.path(1).asText());
                if(dia==null)continue;
                recentes.merge(k,dia,(x,y)->x.isAfter(y)?x:y);
                if("E08".equals(e.path(2).asText())&&"Candidatura realizada".equals(e.path(3).asText()))
                    inscricoes.putIfAbsent(k,dia);
            }
            for(var v:db.sql("select * from candidatura where titular=? and not arquivada order by empresa,cargo,id")
                    .param(titular.get()).query().listOfRows()){
                String k=(String)v.get("id_vaga");
                var r=json.readTree(Objects.toString(v.get("resumo_revisado"),Objects.toString(v.get("dados_origem"),"[]")));
                var d=json.readTree(Objects.toString(v.get("detalhes"),"{}"));
                String criada=r.path(2).asText("");
                if(criada.isBlank())criada=Objects.toString(v.get("criada_local"),"");
                var cadastro=Analises.data(criada);
                var inscricao=Analises.data(r.path(4).asText(""));
                var atual=Analises.data(r.path(16).asText(""));
                if(recentes.containsKey(k)&&(atual==null||recentes.get(k).isAfter(atual)))atual=recentes.get(k);
                vagas.add(new Item((UUID)v.get("id"),((Number)v.get("versao")).longValue(),
                    (String)v.get("empresa"),(String)v.get("cargo"),(String)v.get("status"),(String)v.get("disponibilidade"),
                    (Boolean)v.get("inscrito"),v.get("dados_origem")==null&&k!=null,cadastro,
                    inscricao==null?inscricoes.get(k):inscricao,atual,
                    Analises.data(d.path("prazo").asText(r.path(19).asText(""))),"SIM".equals(r.path(7).asText()),k,
                    criada,r.path(16).asText(""),
                    r.path(17).asText(""),r.path(18).asText("")));
            }
        }
        return new Dados(!"local".equals(conta.getName()) && conta.getPrincipal() instanceof OidcUser oidc ? oidc.getEmail() : "Base local", titular.isPresent(), vagas, csrf.getToken());
    }

    record Descricao(UUID id,String descricao){}
    @GetMapping("/painel/descricoes")
    List<Descricao> descricoes(Authentication conta)throws Exception{
        var lista=new ArrayList<Descricao>();
        for(var v:db.sql("""
            select c.id,c.dados_origem,c.detalhes from candidatura c join conta_google g on g.titular=c.titular
            where not c.arquivada and g.google_sub=? order by c.empresa,c.cargo
            """).param(conta.getName()).query().listOfRows()){
            var r=json.readTree(Objects.toString(v.get("dados_origem"),"[]"));
            var d=json.readTree(Objects.toString(v.get("detalhes"),"{}"));
            String texto=d.path("descricao").asText(r.path(21).asText(""));
            if(!texto.isBlank())lista.add(new Descricao((UUID)v.get("id"),texto));
        }
        return lista;
    }
}
