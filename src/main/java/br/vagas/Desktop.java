package br.vagas;

import java.nio.file.*;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.user.*;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
    @ConditionalOnProperty(name="trilha.offline",havingValue="false",matchIfMissing=true)
    SecurityFilterChain googleLocal(HttpSecurity http,com.fasterxml.jackson.databind.ObjectMapper json) throws Exception {
        Path dir=Path.of(System.getProperty("user.home"),".trilha");
        String titular=Files.readString(dir.resolve("titular.txt")).strip();
        var c=json.readTree(dir.resolve("google.json").toFile()).path("installed");
        if(!titular.contains("@")||!c.hasNonNull("client_secret"))throw new IllegalStateException("Configuração Google incompleta");
        var registro=CommonOAuth2Provider.GOOGLE.getBuilder("google")
            .clientId(c.path("client_id").asText()).clientSecret(c.path("client_secret").asText())
            .scope("openid","email","profile")
            .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
            .redirectUri("http://127.0.0.1:8080/login/oauth2/code/google").build();
        var servico=new OidcUserService();
        return http.authorizeHttpRequests(a->a.requestMatchers("/login","/oauth2/**","/login/**").permitAll()
                .requestMatchers("/","/index.html","/painel/**").authenticated().anyRequest().denyAll())
            .exceptionHandling(e->e.authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint("/login")))
            .oauth2Login(o->o.clientRegistrationRepository(new InMemoryClientRegistrationRepository(registro))
                .userInfoEndpoint(u->u.oidcUserService(req->validar(servico.loadUser(req),titular)))
                .loginPage("/login").defaultSuccessUrl("/",true).failureUrl("/login?erro"))
            .logout(l->l.logoutSuccessUrl("/login").permitAll()).build();
    }

    static OidcUser validar(OidcUser user,String titular){
        if(!Boolean.TRUE.equals(user.getEmailVerified())||!titular.equalsIgnoreCase(user.getEmail()))
            throw new OAuth2AuthenticationException(new OAuth2Error("access_denied"));
        return new DefaultOidcUser(user.getAuthorities(),user.getIdToken(),user.getUserInfo()){
            @Override public String getName(){return "local";}
        };
    }

    @Bean
    @ConditionalOnProperty(name="trilha.offline",havingValue="true")
    SecurityFilterChain local(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a.requestMatchers("/", "/index.html", "/painel/**")
                .authenticated().anyRequest().denyAll())
            .formLogin(l -> l.defaultSuccessUrl("/",true).permitAll())
            .logout(l -> l.logoutSuccessUrl("/login").permitAll()).build();
    }

    @Bean
    @ConditionalOnProperty(name="trilha.offline",havingValue="true")
    InMemoryUserDetailsManager usuario() {
        byte[] bytes = new byte[8];
        new SecureRandom().nextBytes(bytes);
        String senha = HexFormat.of().formatHex(bytes);
        System.out.println("Trilha local | http://127.0.0.1:8080 | Usuario: local | Senha temporaria: " + senha);
        return new InMemoryUserDetailsManager(User.withUsername("local")
            .password("{bcrypt}" + new BCryptPasswordEncoder().encode(senha)).roles("LOCAL").build());
    }

    @Bean
    ApplicationRunner iniciar(JdbcClient db, Importacoes importacoes, com.fasterxml.jackson.databind.ObjectMapper json) {
        return args -> {
            db.sql("merge into conta_google (google_sub,titular) key(google_sub) values('local','local')").update();
            if (args.containsOption("importar-local")) {
                var arquivo = java.nio.file.Path.of(System.getProperty("user.home"),".trilha","carga.json");
                var lote = json.readValue(arquivo.toFile(), Importacoes.Lote.class);
                var resultado = importacoes.carregar("local",lote,true);
                System.out.println("Carga local: " + resultado);
                System.out.println("Vagas locais: " + db.sql("select count(*) from candidatura where titular='local'").query(Long.class).single());
                System.out.println("Eventos locais: " + db.sql("select count(*) from evento where titular='local'").query(Long.class).single());
            }
        };
    }
}
