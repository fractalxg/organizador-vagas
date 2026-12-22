package br.vagas;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Profile("desktop")
@RestController
@RequestMapping("/painel/central")
class Central {
    private final JdbcClient db;
    private final Path dir=Path.of(System.getProperty("user.home"),".trilha","copias");
    private final org.springframework.context.ConfigurableApplicationContext context;
    Central(JdbcClient db,org.springframework.context.ConfigurableApplicationContext context){
        this.db=db;
        this.context=context;
    }

    record Arquivada(UUID id,String empresa,String cargo,long versao){}
    record Compromisso(UUID id,String inicio,String titulo){}
    record Opcoes(int meta,List<Arquivada> lixeira,List<String> backups,List<Compromisso> agenda){}

    @GetMapping
    Opcoes opcoes() throws Exception {
        List<String> arquivos=List.of();
        if(Files.isDirectory(dir))try(var lista=Files.list(dir)){
            arquivos=lista.map(f->f.getFileName().toString()).filter(n->n.endsWith(".zip"))
                .sorted(Comparator.reverseOrder()).toList();
        }
        return new Opcoes(db.sql("select meta from preferencias_local where id=1").query(Integer.class).optional().orElse(5),
            db.sql("select id,empresa,cargo,versao from candidatura where titular='local' and arquivada order by empresa")
                .query(Arquivada.class).list(),arquivos,
            db.sql("select id,inicio,titulo from compromisso_local order by inicio").query(Compromisso.class).list());
    }

    @Transactional
    @PostMapping("/lixeira/{id}")
    void mover(@PathVariable UUID id,@RequestParam long versao,@RequestParam boolean excluir){
        db.sql("select titular from conta_google where google_sub='local' for update").query(String.class).single();
        if(db.sql("update candidatura set arquivada=?,versao=versao+1 where titular='local' and id=? and versao=? and arquivada=?")
            .params(excluir,id,versao,!excluir).update()!=1)throw new ResponseStatusException(CONFLICT);
    }

    @PostMapping("/meta")
    void definir(@RequestParam int valor){
        if(valor<1||valor>999)throw new ResponseStatusException(BAD_REQUEST);
        db.sql("merge into preferencias_local(id,meta) key(id) values(1,?)").param(valor).update();
    }

    @PostMapping("/agenda")
    void criar(@RequestBody Compromisso c){
        if(c.titulo()==null||c.titulo().isBlank()||c.titulo().length()>160||c.inicio()==null||c.inicio().length()!=16)
            throw new ResponseStatusException(BAD_REQUEST);
        try{LocalDateTime.parse(c.inicio());}catch(DateTimeException e){throw new ResponseStatusException(BAD_REQUEST);}
        db.sql("insert into compromisso_local(id,inicio,titulo) values(?,?,?)")
            .params(UUID.randomUUID(),c.inicio(),c.titulo().strip()).update();
    }

    @PostMapping("/agenda/{id}")
    void cancelar(@PathVariable UUID id){
        db.sql("delete from compromisso_local where id=?").param(id).update();
    }

    @PostMapping("/encerrar")
    void encerrar(){
        Thread.ofPlatform().start(()->{
            try{Thread.sleep(800);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            context.close();
        });
    }

    @PostMapping("/backup")
    synchronized void backup() throws Exception {
        Files.createDirectories(dir);
        Path arquivo=dir.resolve("trilha-"+LocalDateTime.now().toString().replace(':','-')+".zip");
        db.sql("backup to '"+arquivo.toString().replace("'","''")+"'").update();
    }
}
