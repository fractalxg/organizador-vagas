package br.vagas;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.*;
import org.springframework.security.oauth2.core.oidc.user.*;
import static org.junit.jupiter.api.Assertions.*;

class EntradaTest {
    OidcUser conta(boolean verificada){
        return new DefaultOidcUser(List.of(),new OidcIdToken("teste",Instant.now(),Instant.now().plusSeconds(60),
            Map.of("sub","123","email","teste@example.com","email_verified",verificada)));
    }
    @Test void exigeTitularVerificado(){
        assertThrows(OAuth2AuthenticationException.class,()->Desktop.validar(conta(false),"teste@example.com"));
        assertThrows(OAuth2AuthenticationException.class,()->Desktop.validar(conta(true),"outro@example.com"));
        assertEquals("local",Desktop.validar(conta(true),"teste@example.com").getName());
    }
}
