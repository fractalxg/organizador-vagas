package br.vagas;

import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.*;

@Profile("desktop")
@RestController
@RequestMapping("/painel/api")
class Documentacao {
    private static final String BASE="META-INF/resources/webjars/swagger-ui/5.30.2/";
    @GetMapping(value="/swagger.css",produces="text/css")
    ClassPathResource css(){return new ClassPathResource(BASE+"swagger-ui.css");}
    @GetMapping(value="/swagger.js",produces="application/javascript")
    ClassPathResource js(){return new ClassPathResource(BASE+"swagger-ui-bundle.js");}
    @GetMapping(value="/swagger",produces="text/html;charset=UTF-8")
    String pagina(){
        return """
          <!doctype html><html lang="pt-BR"><meta charset="utf-8"><title>Trilha · API</title>
          <link rel="stylesheet" href="/painel/api/swagger.css">
          <div id="api"></div><script src="/painel/api/swagger.js"></script>
          <script>SwaggerUIBundle({url:'/painel/api/openapi.json',dom_id:'#api',validatorUrl:null,
          persistAuthorization:false,queryConfigEnabled:false,supportedSubmitMethods:['get']})</script></html>
          """;
    }
}
