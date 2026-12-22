package br.vagas;

import java.util.*;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@Profile("desktop")
@RequestMapping("/api/v1")
class ApiLocal {
    private final VagasWeb vagas;
    private final Analises analises;
    private final Central central;
    private final JdbcClient db;
    ApiLocal(VagasWeb vagas,Analises analises,Central central,JdbcClient db){
        this.vagas=vagas;this.analises=analises;this.central=central;this.db=db;
    }

    record Item(UUID id,String empresa,String cargo,String status,String disponibilidade,Boolean inscrito,long versao){}
    record Ficha(Item vaga,VagasWeb.Campos campos,List<VagasWeb.Evento> historico){}
    record Indicadores(int inscritas,int retornos,int entrevistas,int propostas,int semData,Map<String,Integer> meses){}
    record Agenda(List<Analises.Prazo> prazos,List<Central.Compromisso> compromissos){}
    private static final String SELECT="select id,empresa,cargo,status,disponibilidade,inscrito,versao from candidatura where not arquivada and titular=?";

    @GetMapping("/vagas")
    List<Item> listar(Authentication auth){
        return db.sql(SELECT+" order by empresa,cargo,id").param(auth.getName()).query(Item.class).list();
    }
    @GetMapping("/vagas/{id}")
    @org.springframework.transaction.annotation.Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Ficha ficha(Authentication auth,@PathVariable UUID id)throws Exception{
        var vaga=db.sql(SELECT+" and id=?").params(auth.getName(),id).query(Item.class).optional()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        return new Ficha(vaga,vagas.ficha(auth,id).campos(),vagas.historico(auth,id));
    }
    @PatchMapping("/vagas/{id}") @ResponseStatus(NO_CONTENT)
    void editar(Authentication auth,@PathVariable UUID id,@Valid @RequestBody VagasWeb.Edicao dados)throws Exception{
        vagas.editar(auth,id,dados);
    }
    @GetMapping("/analises/indicadores")
    Indicadores indicadores(Authentication auth)throws Exception{
        var a=analises.analisar(auth);
        return new Indicadores(a.inscritas(),a.retornos(),a.entrevistas(),a.propostas(),a.semData(),a.meses());
    }
    @GetMapping("/analises/tecnologias")
    Map<String,Integer> tecnologias(Authentication auth)throws Exception{return analises.analisar(auth).tecnologias();}
    @GetMapping("/agenda")
    Agenda agenda(Authentication auth)throws Exception{return new Agenda(analises.analisar(auth).agenda(),central.opcoes().agenda());}
}
