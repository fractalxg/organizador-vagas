package br.vagas;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@Profile("desktop")
@ConditionalOnProperty(name="trilha.offline",havingValue="false",matchIfMissing=true)
@RestController
class Entrada {
    @GetMapping(value="/login",produces="text/html;charset=UTF-8")
    String entrar(@RequestParam(required=false) String erro){
        return """
            <!doctype html><html lang="pt-BR"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>Entrar · Trilha</title>
            <style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:radial-gradient(ellipse at top left,#234859,#102034 65%);color:white;font:16px system-ui}
            main{width:min(82%,380px)}h1{font-size:48px;letter-spacing:-2px;margin:12px 0}
            small{color:#76e6bd;letter-spacing:3px}p{color:#cedbe6;line-height:1.6}
            a{display:block;background:white;color:#142639;font-weight:650;padding:16px;border-radius:14px;text-align:center;text-decoration:none;margin:30px 0}</style>
            <main><small>TRILHA / 0.9.1</small><h1>Suas vagas</h1>
            <p>Entre com a conta Google vinculada a este computador para acompanhar suas candidaturas.</p>
            <a href="/oauth2/authorization/google">Entrar com Google</a>
            """+(erro==null?"":"<p role=alert>Acesso recusado. Confira a conta autorizada e a conexão.</p>")+"</main></html>";
    }
}
