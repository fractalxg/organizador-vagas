package br.vagas;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.KeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpMethod.*;

@Profile("desktop")
@RestController
@RequestMapping("/painel/api")
class AcessoLocal {
    enum Cliente { kotlin, muse }
    record Permissao(String id, Instant expira){}
    record Credencial(String token,Instant expira){}
    private final Map<Cliente,Permissao> ativos=new ConcurrentHashMap<>();
    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;
    private static final String EMISSOR="urn:trilha:desktop";

    AcessoLocal() throws Exception {
        var gerador=KeyGenerator.getInstance("HmacSHA256");
        gerador.init(256);
        var chave=gerador.generateKey();
        encoder=new NimbusJwtEncoder(new ImmutableSecret<>(chave));
        decoder=NimbusJwtDecoder.withSecretKey(chave).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(EMISSOR),jwt->{
            var p=ativos.entrySet().stream().filter(e->e.getKey().name().equals(jwt.getClaimAsString("cliente")))
                .map(Map.Entry::getValue).findFirst();
            if(jwt.getAudience().contains("trilha-api")&&"local".equals(jwt.getSubject())
                &&p.filter(x->x.id().equals(jwt.getId())&&x.expira().isAfter(Instant.now())).isPresent())
                return OAuth2TokenValidatorResult.success();
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        }));
    }

    @Bean @Order(1)
    SecurityFilterChain integracoes(HttpSecurity http) throws Exception {
        return http.securityMatcher("/api/**","/mcp")
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(c->c.disable())
            .authorizeHttpRequests(a->a
                .requestMatchers(GET,"/api/v1/analises/resumo","/api/v1/analises/processos","/api/v1/analises/tecnologias","/api/v1/analises/indicadores").hasAuthority("SCOPE_analises:ler")
                .requestMatchers(GET,"/api/v1/vagas","/api/v1/vagas/{id}","/api/v1/agenda").hasAuthority("SCOPE_vagas:ler")
                .requestMatchers(PATCH,"/api/v1/vagas/{id}").hasAuthority("SCOPE_vagas:editar")
                .requestMatchers("/mcp").hasAuthority("SCOPE_mcp:ler")
                .anyRequest().denyAll())
            .oauth2ResourceServer(o->o.jwt(j->j.decoder(decoder))).build();
    }

    @GetMapping("/ativos")
    Map<String,Instant> ativos(){
        var resposta=new TreeMap<String,Instant>();
        ativos.forEach((k,v)->{if(v.expira().isAfter(Instant.now()))resposta.put(k.name(),v.expira());});
        return resposta;
    }

    @PostMapping("/{cliente}/gerar")
    Credencial gerar(@PathVariable Cliente cliente){
        var agora=Instant.now();
        var p=new Permissao(UUID.randomUUID().toString(),agora.plusSeconds(3600));
        var claims=JwtClaimsSet.builder().issuer(EMISSOR).audience(List.of("trilha-api")).subject("local")
            .id(p.id()).issuedAt(agora).expiresAt(p.expira()).claim("cliente",cliente.name())
            .claim("scope",cliente==Cliente.kotlin?"analises:ler vagas:ler vagas:editar":"analises:ler mcp:ler").build();
        var token=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims));
        ativos.put(cliente,p);
        return new Credencial(token.getTokenValue(),p.expira());
    }
    @PostMapping("/{cliente}/revogar")
    Map<String,Instant> revogar(@PathVariable Cliente cliente){ativos.remove(cliente);return ativos();}
}
