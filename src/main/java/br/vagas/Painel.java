package br.vagas;

import java.util.List;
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

    Painel(JdbcClient db) {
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

    record Item(java.util.UUID id, long versao, String empresa, String cargo, String status, String disponibilidade, Boolean inscrito, boolean local) {}
    record Dados(String email, boolean vinculada, List<Item> vagas, String csrf) {}

    @GetMapping("/painel/dados")
    Dados dados(Authentication conta, CsrfToken csrf) {
        var titular = db.sql("select titular from conta_google where google_sub=?")
            .param(conta.getName()).query(String.class).optional();
        var vagas = titular.map(id -> db.sql("""
            select id,versao,empresa,cargo,status,disponibilidade,inscrito,(dados_origem is null and id_vaga is not null) as local from candidatura
            where titular=? and not arquivada order by empresa,cargo,id
            """).param(id).query(Item.class).list()).orElseGet(List::of);
        return new Dados(!"local".equals(conta.getName()) && conta.getPrincipal() instanceof OidcUser oidc ? oidc.getEmail() : "Base local", titular.isPresent(), vagas, csrf.getToken());
    }
}
