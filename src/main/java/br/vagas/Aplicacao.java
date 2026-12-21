package br.vagas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@SpringBootApplication
public class Aplicacao {
    public static void main(String[] args) {
        var contexto = SpringApplication.run(Aplicacao.class, args);
        if (java.util.Arrays.asList(args).contains("--importar-local") && contexto.getEnvironment().matchesProfiles("desktop")) contexto.close();
    }

    @Bean
    @org.springframework.context.annotation.Profile("!desktop")
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        return http.csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .oauth2ResourceServer(o -> o.jwt(j -> {}))
            .authorizeHttpRequests(a -> a
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/importacoes").hasAuthority("SCOPE_vagas:importar")
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/analises/resumo", "/api/v1/analises/processos").hasAuthority("SCOPE_analises:ler")
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/candidaturas").hasAuthority("SCOPE_vagas:ler")
                .requestMatchers(org.springframework.http.HttpMethod.PATCH, "/api/v1/candidaturas/*").hasAuthority("SCOPE_vagas:editar")
                .anyRequest().denyAll()).build();
    }
}
