package br.vagas;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("desktop")
class McpLocal {
    private final ApiLocal api;
    private final ObjectMapper json;
    private static final List<String> VERSOES=List.of("2025-11-25","2025-06-18","2025-03-26");
    private static final Map<String,String> FERRAMENTAS=Map.of(
        "indicadores","Totais de inscrições, retornos, entrevistas, propostas e inscrições por mês.",
        "tecnologias","Número de descrições de vagas que mencionam cada tecnologia.");
    McpLocal(ApiLocal api,ObjectMapper json){this.api=api;this.json=json;}

    private ResponseEntity<?> erro(JsonNode id,int codigo,String texto){
        return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",id,"error",Map.of("code",codigo,"message",texto)));
    }

    @PostMapping(value="/mcp",consumes="application/json",produces="application/json")
    ResponseEntity<?> chamar(Authentication conta,@RequestHeader(value="Origin",required=false) String origem,
            @RequestHeader(value="MCP-Protocol-Version",required=false) String versao,@RequestBody JsonNode req)throws Exception{
        if(origem!=null&&!origem.equals("http://127.0.0.1:8080"))return ResponseEntity.status(403).build();
        if(versao!=null&&!VERSOES.contains(versao))return ResponseEntity.badRequest().build();
        var id=req.path("id");
        String metodo=req.path("method").asText("");
        if(!"2.0".equals(req.path("jsonrpc").asText())||metodo.isBlank())
            return erro(json.nullNode(),-32600,"Requisição inválida");
        if(!req.has("id"))return ResponseEntity.accepted().build();
        if(!id.isIntegralNumber()&&!id.isTextual())return erro(json.nullNode(),-32600,"ID inválido");
        var params=req.path("params");
        Object result;
        switch(metodo){
            case "initialize"->{
                var solicitada=params.path("protocolVersion").asText();
                result=Map.of("protocolVersion",VERSOES.contains(solicitada)?solicitada:VERSOES.getFirst(),
                    "capabilities",Map.of("tools",Map.of()),"serverInfo",Map.of("name","trilha","version","1.0.0"));
            }
            case "ping"->result=Map.of();
            case "tools/list"->result=Map.of("tools",FERRAMENTAS.entrySet().stream().map(e->
                Map.of("name",e.getKey(),"description",e.getValue(),"annotations",Map.of("readOnlyHint",true),
                    "inputSchema",Map.of("type","object","properties",Map.of(),"additionalProperties",false))).toList());
            case "tools/call"->{
                String nome=params.path("name").asText("");
                if(!FERRAMENTAS.containsKey(nome)||params.has("arguments")&&(!params.get("arguments").isObject()||params.get("arguments").size()>0))
                    return erro(id,-32602,"Ferramenta ou argumentos inválidos");
                Object dados=nome.equals("indicadores")?api.indicadores(conta):api.tecnologias(conta);
                result=Map.of("content",List.of(Map.of("type","text","text",json.writeValueAsString(dados))));
            }
            default->{return erro(id,-32601,"Método indisponível");}
        }
        return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",id,"result",result));
    }
}
