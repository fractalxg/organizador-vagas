package br.vagas;

import java.security.SecureRandom;
import java.util.HexFormat;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@Profile("desktop")
class Desktop {
    @Bean
    SecurityFilterChain local(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a.requestMatchers("/", "/index.html", "/painel/**")
                .authenticated().anyRequest().denyAll())
            .formLogin(l -> l.defaultSuccessUrl("/",true).permitAll())
            .logout(l -> l.logoutSuccessUrl("/login").permitAll()).build();
    }

    @Bean
    InMemoryUserDetailsManager usuario() {
        byte[] bytes = new byte[8];
        new SecureRandom().nextBytes(bytes);
        String senha = HexFormat.of().formatHex(bytes);
        System.out.println("Trilha local | http://127.0.0.1:8080 | Usuario: local | Senha temporaria: " + senha);
        return new InMemoryUserDetailsManager(User.withUsername("local")
            .password("{bcrypt}" + new BCryptPasswordEncoder().encode(senha)).roles("LOCAL").build());
    }

    @Bean
    ApplicationRunner iniciar(JdbcClient db) {
        return args -> db.sql("merge into conta_google (google_sub,titular) key(google_sub) values('local','local')").update();
    }
}
