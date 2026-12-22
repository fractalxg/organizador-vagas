package br.vagas;

import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpSession;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Profile("desktop")
@RestController
@RequestMapping("/painel/sheets")
class Sheets {
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Path dir=Path.of(System.getProperty("user.home"),".trilha");
    private static final String CALLBACK="http://127.0.0.1:8080/painel/sheets/retorno";
    private final List<List<String>> headers;

    Sheets(ObjectMapper json) throws Exception {
        this.json=json;
        try(var stream=Sheets.class.getResourceAsStream("/colunas.json")){
            headers=json.readValue(stream,new com.fasterxml.jackson.core.type.TypeReference<>() {});
        }
    }

    String alvo() throws Exception {
        String id=Files.readString(dir.resolve("planilha.txt")).strip();
        if(!id.matches("[a-zA-Z0-9_-]{20,120}"))throw new ResponseStatusException(BAD_REQUEST);
        return id;
    }

    private JsonNode cliente() throws Exception {
        var c=json.readTree(dir.resolve("google.json").toFile()).path("installed");
        if(!c.hasNonNull("client_id")||!c.hasNonNull("client_secret"))throw new ResponseStatusException(BAD_REQUEST);
        return c;
    }

    @GetMapping("/estado")
    Map<String,Object> estado(HttpSession session){
        try{
            cliente();
            return Map.of("alvo",alvo(),"conectado",ativo()||session.getAttribute("tokenSheets")!=null);
        }catch(Exception e){return Map.of("conectado",false);}
    }

    private static String form(Map<String,String> values){
        var out=new StringJoiner("&");
        values.forEach((k,v)->out.add(k+"="+URLEncoder.encode(v,UTF_8)));
        return out.toString();
    }

    @PostMapping("/conectar")
    Map<String,String> conectar(HttpSession session,@RequestParam(defaultValue="false") boolean auto,@RequestParam(defaultValue="false") boolean drive) throws Exception {
        session.setAttribute("automatico",auto?alvo():"");
        session.setAttribute("drive",drive&&auto);
        var state=UUID.randomUUID().toString();
        var verifier=UUID.randomUUID().toString()+UUID.randomUUID();
        session.setAttribute("googleState",state);
        session.setAttribute("verifier",verifier);
        var challenge=Base64.getUrlEncoder().withoutPadding().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8)));
        return Map.of("url","https://accounts.google.com/o/oauth2/v2/auth?"+form(Map.of(
            "client_id",cliente().path("client_id").asText(),"redirect_uri",CALLBACK,
            "response_type","code","state",state,"code_challenge",challenge,"code_challenge_method","S256",
            "scope","https://www.googleapis.com/auth/spreadsheets"+(drive&&auto?" https://www.googleapis.com/auth/drive":""),"access_type",auto?"offline":"online","prompt",auto?"consent":"select_account")));
    }

    @GetMapping("/retorno")
    RedirectView retorno(HttpSession session,@RequestParam String state,@RequestParam String code) throws Exception {
        if(!state.equals(session.getAttribute("googleState")))throw new ResponseStatusException(FORBIDDEN);
        session.removeAttribute("googleState");
        var c=cliente();
        var body=form(Map.of("code",code,"redirect_uri",CALLBACK,"grant_type","authorization_code",
            "code_verifier",(String)session.getAttribute("verifier"),"client_id",c.path("client_id").asText(),
            "client_secret",c.path("client_secret").asText()));
        session.removeAttribute("verifier");
        var result=executar(HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/token"))
            .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)));
        String token=result.path("access_token").asText("");
        if(token.isBlank())throw new ResponseStatusException(UNAUTHORIZED);
        String destino=(String)session.getAttribute("automatico");
        session.removeAttribute("automatico");
        if(!destino.isEmpty()){
            if(!destino.equals(alvo()))throw new ResponseStatusException(CONFLICT);
            String refresh=result.path("refresh_token").asText("");
            if(refresh.isBlank())throw new ResponseStatusException(UNAUTHORIZED);
            boolean drive=Boolean.TRUE.equals(session.getAttribute("drive"));
            if(drive&&!Arrays.asList(result.path("scope").asText().split(" ")).contains("https://www.googleapis.com/auth/drive"))
                throw new ResponseStatusException(FORBIDDEN);
            guardar(destino,c.path("client_id").asText(),refresh,drive);
        }
        session.setAttribute("tokenSheets",token);
        session.removeAttribute("previa");
        return new RedirectView("/?sheets=ok");
    }

    private JsonNode executar(HttpRequest.Builder req) throws Exception {
        var r=http.send(req.timeout(Duration.ofSeconds(25)).build(),HttpResponse.BodyHandlers.ofString());
        if(r.statusCode()/100!=2)throw new ResponseStatusException(r.statusCode()==401?UNAUTHORIZED:BAD_GATEWAY);
        return json.readTree(r.body());
    }

    private HttpRequest.Builder api(HttpSession session,String id,String path) throws Exception {
        var token=session==null||ativo()?acesso(id):session.getAttribute("tokenSheets");
        if(token==null)throw new ResponseStatusException(UNAUTHORIZED);
        return HttpRequest.newBuilder(URI.create("https://sheets.googleapis.com/v4/spreadsheets/"+id+"/values:"+path))
            .header("Authorization","Bearer "+token);
    }

    Importacoes.Lote ler(HttpSession session,String id) throws Exception {
        var ranges=executar(api(session,id,"batchGet?ranges="+URLEncoder.encode("'Página1'!A:V",UTF_8)
            +"&ranges="+URLEncoder.encode("'Histórico'!A:L",UTF_8))).path("valueRanges");
        return new Importacoes.Lote(linhas(ranges.path(0),0),linhas(ranges.path(1),1));
    }

    private List<List<String>> linhas(JsonNode range,int index){
        var result=new ArrayList<List<String>>();
        var header=headers.get(index);
        var rows=range.path("values");
        if(!json.valueToTree(header).equals(rows.path(0)))throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        for(int i=1;i<rows.size();i++){
            var row=new ArrayList<String>();
            for(int j=0;j<header.size();j++)row.add(rows.path(i).path(j).asText(""));
            result.add(row);
        }
        return result;
    }

    void enviar(HttpSession session,String id,List<Map<String,Object>> mudancas) throws Exception {
        if(mudancas.isEmpty())return;
        var body=json.writeValueAsString(Map.of("valueInputOption","RAW","data",mudancas));
        executar(api(session,id,"batchUpdate").header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private final Path arquivo=dir.resolve("automatico.dpapi");
    private String bearer, destinoAtual;
    private long vence;

    void backup(Sincronia.Plano p) throws Exception {
        var pasta=Files.createDirectories(dir.resolve("backups"));
        var tmp=Files.createTempFile(pasta,"sync",".tmp");
        json.writeValue(tmp.toFile(),p);
        Files.move(tmp,pasta.resolve("sync-"+System.currentTimeMillis()+".json"));
        try(var lista=Files.list(pasta)){
            for(var f:lista.filter(x->x.getFileName().toString().matches("sync-[0-9]+[.]json"))
                    .sorted(Comparator.reverseOrder()).skip(20).toList())Files.deleteIfExists(f);
        }
    }

    boolean ativo(){return Files.isRegularFile(arquivo);}

    // DPAPI CurrentUser. Segredos passam somente pelos fluxos do processo.
    private String proteger(String valor,boolean cifrar) throws Exception {
        String comando="$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Security; "+
            "$v=[Convert]::FromBase64String([Console]::ReadLine()); "+
            "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::"+
            (cifrar?"Protect":"Unprotect")+"($v,$null,[Security.Cryptography.DataProtectionScope]::CurrentUser))";
        var exe=Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
        var proc=new ProcessBuilder(exe.toString(),"-NoProfile","-NonInteractive","-Command",comando)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{
            try(var out=proc.getOutputStream()){out.write((valor+"\r\n").getBytes(UTF_8));}
            if(!proc.waitFor(10,java.util.concurrent.TimeUnit.SECONDS)||proc.exitValue()!=0)
                throw new IllegalStateException();
            String resposta=new String(proc.getInputStream().readAllBytes(),UTF_8).strip();
            if(resposta.isEmpty())throw new IllegalStateException();
            return resposta;
        }finally{proc.destroyForcibly();}
    }

    private synchronized void guardar(String id,String cliente,String refresh,boolean drive) throws Exception {
        var dados=json.writeValueAsBytes(Map.of("id",id,"cliente",cliente,"refresh",refresh,"drive",drive));
        var tmp=Files.createTempFile(dir,"oauth",".tmp");
        Files.writeString(tmp,proteger(Base64.getEncoder().encodeToString(dados),true));
        Files.move(tmp,arquivo,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        bearer=null;driveAtivo=false;
    }

    synchronized void parar() throws Exception {
        Files.deleteIfExists(arquivo);
        bearer=null;driveAtivo=false;
    }

    private synchronized String acesso(String id) throws Exception {
        if(!ativo())throw new ResponseStatusException(UNAUTHORIZED);
        if(bearer!=null&&id.equals(destinoAtual)&&System.currentTimeMillis()<vence)return bearer;
        var salvo=json.readTree(Base64.getDecoder().decode(proteger(Files.readString(arquivo),false)));
        var c=cliente();
        if(!id.equals(salvo.path("id").asText())||!c.path("client_id").equals(salvo.path("cliente")))
            throw new ResponseStatusException(CONFLICT);
        String body=form(Map.of("grant_type","refresh_token","refresh_token",salvo.path("refresh").asText(),
            "client_id",c.path("client_id").asText(),"client_secret",c.path("client_secret").asText()));
        var r=executar(HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/token"))
            .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)));
        String token=r.path("access_token").asText("");
        if(token.isBlank())throw new ResponseStatusException(UNAUTHORIZED);
        vence=System.currentTimeMillis()+1000L*(r.path("expires_in").asLong(3600)-90);
        driveAtivo=salvo.path("drive").asBoolean(false);
        destinoAtual=id;
        return bearer=token;
    }

    private volatile boolean driveAtivo;
    boolean driveAtivo(){return driveAtivo&&ativo();}
    synchronized String tokenDrive() throws Exception {
        var t=acesso(alvo());
        return driveAtivo?t:null;
    }
}