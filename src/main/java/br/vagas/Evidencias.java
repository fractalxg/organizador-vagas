package br.vagas;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Profile("desktop")
@Service
class Evidencias {
    private static final int MAX=5*1024*1024;
    private static final Pattern LINK=Pattern.compile("https://drive[.]google[.]com/file/d/([A-Za-z0-9_-]{10,160})(?:/.*)?");
    private static final String API="https://www.googleapis.com/drive/v3/files";
    private final HttpClient http;
    private static final HttpClient PADRAO=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final JdbcClient db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Sheets sheets;

    @org.springframework.beans.factory.annotation.Autowired
    Evidencias(JdbcClient db,ObjectMapper json,TransactionTemplate tx,Sheets sheets){this(db,json,tx,sheets,PADRAO);}
    Evidencias(JdbcClient db,ObjectMapper json,TransactionTemplate tx,Sheets sheets,HttpClient http){
        this.http=http;
        this.db=db;this.json=json;this.tx=tx;this.sheets=sheets;
    }
    String pasta() throws Exception {
        var id=Files.readString(Path.of(System.getProperty("user.home"),".trilha","evidencias.txt")).strip();
        if(!id.matches("[a-zA-Z0-9_-]{10,160}"))throw new IllegalStateException();
        return id;
    }
    private HttpRequest.Builder req(String uri,String token){
        return HttpRequest.newBuilder(URI.create(uri)).timeout(Duration.ofSeconds(40)).header("Authorization","Bearer "+token);
    }
    private JsonNode dados(String uri,String token) throws Exception {
        var r=http.send(req(uri,token).build(),HttpResponse.BodyHandlers.ofString());
        if(r.statusCode()!=200)throw new IllegalStateException();
        return json.readTree(r.body());
    }
    private static final String FILTRO=" from anexo a join candidatura c on c.id=a.vaga where c.titular='local' and not c.arquivada and a.drive is null and a.evento is not null";
    boolean pendente(){return db.sql("select count(*)"+FILTRO).query(Integer.class).single()>0;}
    private static String mime(String nome){
        return switch(nome.substring(nome.lastIndexOf('.')+1).toLowerCase(Locale.ROOT)){
            case "jpg","jpeg"->"image/jpeg";case "png"->"image/png";case "gif"->"image/gif";
            case "webp"->"image/webp";case "txt"->"text/plain";case "pdf"->"application/pdf";
            default->throw new IllegalArgumentException();
        };
    }
    private void conferirPasta(String token,String pasta) throws Exception {
        var p=dados(API+"/"+pasta+"?fields=name,trashed,shared,ownedByMe",token);
        if(p.path("trashed").asBoolean(true)||p.path("shared").asBoolean(true)||!p.path("ownedByMe").asBoolean()
            ||!"Organizador de Vagas - Evidências".equals(p.path("name").asText()))throw new IllegalStateException();
    }

    void enviar() throws Exception {
        if(!pendente())return;
        var token=sheets.tokenDrive();if(token==null)return;
        String pasta=pasta();conferirPasta(token,pasta);
        for(var a:db.sql("select a.id,a.nome,a.evento,a.reserva,c.id_vaga"+FILTRO+" limit 5").query().listOfRows()){
            UUID id=(UUID)a.get("id");
            String evento=(String)a.get("evento"),reserva=(String)a.get("reserva");
            String nome=a.get("id_vaga")+"-"+id+"-"+a.get("nome");
            if(reserva==null){
                reserva=dados(API+"/generateIds?count=1&space=drive",token).path("ids").path(0).asText();
                if(!reserva.matches("[a-zA-Z0-9_-]{10,160}"))throw new IllegalStateException();
                db.sql("update anexo set reserva=? where id=?").params(reserva,id).update();
            }
            var bytes=db.sql("select conteudo from anexo where id=?").param(id).query((r,i)->r.getBytes(1)).single();
            if(bytes.length>MAX)throw new IllegalArgumentException();
            String boundary="trilha"+UUID.randomUUID();
            String metadados=json.writeValueAsString(Map.of("id",reserva,"name",nome,"parents",List.of(pasta)));
            var body=HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofString("--"+boundary+"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"+metadados+
                    "\r\n--"+boundary+"\r\nContent-Type: "+mime(nome)+"\r\n\r\n"),
                HttpRequest.BodyPublishers.ofByteArray(bytes),HttpRequest.BodyPublishers.ofString("\r\n--"+boundary+"--\r\n"));
            var r=http.send(req("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",token)
                .header("Content-Type","multipart/related; boundary="+boundary).POST(body).build(),HttpResponse.BodyHandlers.discarding());
            if(r.statusCode()==409){
                var f=dados(API+"/"+reserva+"?fields=name,parents,trashed",token);
                if(!nome.equals(f.path("name").asText())||!pasta.equals(f.path("parents").path(0).asText())||f.path("trashed").asBoolean(true))
                    throw new IllegalStateException();
            }else if(r.statusCode()/100!=2)throw new IllegalStateException();
            vincular(id,evento,reserva);
        }
    }

    void vincular(UUID id,String evento,String drive){
        tx.executeWithoutResult(s->{
            db.sql("select titular from conta_google where google_sub='local' for update").query(String.class).single();
            var grupo=db.sql("select id_vaga from evento where titular='local' and id_evento=?").param(evento).query(String.class).single();
            for(String raw:db.sql("select dados_origem from evento where titular='local' and id_vaga=?").param(grupo).query(String.class).list()){
                try{
                    var e=(ArrayNode)json.readTree(raw);
                    if(!e.path(8).asText().equals(evento)&&!e.path(10).asText().contains("\"origemEventoId\":\""+evento+"\""))continue;
                    String url="https://drive.google.com/file/d/"+drive+"/view";
                    String links=e.path(5).asText();
                    if(!links.contains(url))e.set(5,json.getNodeFactory().textNode(links.isEmpty()?url:links+"\n"+url));
                    db.sql("update evento set dados_origem=? where titular='local' and id_evento=?")
                        .params(json.writeValueAsString(e),e.path(8).asText()).update();
                }catch(Exception ex){throw new IllegalStateException(ex);}
            }
            db.sql("update anexo set drive=? where id=?").params(drive,id).update();
        });
    }

    void receber() throws Exception {
        if(!sheets.driveAtivo())return;
        String token=sheets.tokenDrive(),pasta=pasta();
        int tentativas=0;
        for(var row:db.sql("""
            select c.id,e.id_evento,e.dados_origem from candidatura c join evento e on e.titular=c.titular and e.id_vaga=c.id_vaga
            where c.titular='local' and not c.arquivada and e.dados_origem like '%drive.google.com/file/d/%'
            """).query().listOfRows()){
            var e=json.readTree(row.get("dados_origem").toString());
            if("EXCLUÍDO".equals(e.path(9).asText()))continue;
            for(var link:e.path(5).asText().lines().toList()){
                var m=LINK.matcher(link.strip());if(!m.matches())continue;
                String id=m.group(1);
                if(db.sql("select count(*) from anexo where vaga=? and evento=? and drive=?")
                    .params(row.get("id"),row.get("id_evento"),id).query(Integer.class).single()>0)continue;
                if(++tentativas>15)return;
                var f=dados(API+"/"+id+"?fields=name,parents,trashed,size,mimeType",token);
                if(!pasta.equals(f.path("parents").path(0).asText())||f.path("trashed").asBoolean(true)||f.path("size").asLong(MAX+1)>MAX)continue;
                String nome=f.path("name").asText().replaceAll("[/\\\\\\p{Cntrl}]","_");
                if(!nome.matches("(?i).+[.](pdf|png|jpe?g|webp|gif|txt)")||!mime(nome).equals(f.path("mimeType").asText()))continue;
                var r=http.send(req(API+"/"+id+"?alt=media",token).build(),HttpResponse.BodyHandlers.ofInputStream());
                try(var in=r.body()){
                    if(r.statusCode()!=200)throw new IllegalStateException();
                    byte[] bytes=in.readNBytes(MAX+1);
                    if(bytes.length==0||bytes.length>MAX)continue;
                    db.sql("insert into anexo(id,vaga,nome,conteudo,evento,drive) values(?,?,?,?,?,?)")
                        .params(UUID.randomUUID(),row.get("id"),nome.substring(Math.max(0,nome.length()-255)),bytes,row.get("id_evento"),id).update();
                }
            }
        }
    }
}
