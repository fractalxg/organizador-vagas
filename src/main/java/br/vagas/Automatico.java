package br.vagas;

import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@Profile("desktop")
@RestController
@RequestMapping("/painel/sheets")
class Automatico {
    private final Sheets sheets;
    private final Sincronia sync;
    private final ScheduledExecutorService fila=Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean pendente=new AtomicBoolean();
    private volatile String estado="Aguardando sincronização";
    private volatile long revisao;

    private final Evidencias drive;
    Automatico(Sheets sheets,Sincronia sync,Evidencias drive){
        this.drive=drive;
        this.sheets=sheets;
        this.sync=sync;
    }

    @EventListener(ApplicationReadyEvent.class)
    void iniciar(){fila.scheduleWithFixedDelay(this::rodar,0,60,TimeUnit.SECONDS);}

    @PreDestroy void fechar(){fila.shutdownNow();}

    @GetMapping("/status")
    Map<String,Object> status(){
        boolean ativo=sheets.ativo();
        return Map.of("ativo",ativo,"drive",sheets.driveAtivo(),"estado",ativo?estado:"Sincronização manual","revisao",revisao);
    }

    @org.springframework.transaction.event.TransactionalEventListener
    void depoisDeSalvar(VagasWeb.Alteracao evento){agendar();}

    @PostMapping("/agendar")
    Map<String,Object> agendar(){
        if(sheets.ativo()&&pendente.compareAndSet(false,true)){
            estado="Alterações pendentes";
            fila.execute(()->{pendente.set(false);rodar();});
        }
        return status();
    }

    @PostMapping("/parar")
    synchronized Map<String,Object> parar() throws Exception {
        sheets.parar();
        return status();
    }

    private synchronized void rodar(){
        if(!sheets.ativo())return;
        estado="Sincronizando…";
        try{
            boolean falha=false;
            try{drive.enviar();}catch(Exception e){falha=true;}
            int conflitos=sync.automatico();
            try{drive.receber();}catch(Exception e){falha=true;}
            revisao++;
            estado=conflitos==0?"Sincronizado":"Conflitos para revisar · "+conflitos;
            if(falha)estado+=" · Falha no Drive, confira a API e a autorização";
            else if(drive.pendente())estado+=" · Anexos aguardando Drive";
        }catch(java.io.IOException e){
            estado="Falha de conexão ou arquivo · nova tentativa em 60 s";
        }catch(Exception e){
            estado="Falha ao sincronizar · confira a planilha e a autorização";
        }
    }
}
