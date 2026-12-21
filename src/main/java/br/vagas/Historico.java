package br.vagas;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;

// Projeção de eventos já registrados. Não autoriza novas transições.
final class Historico {
    record Evento(LocalDateTime data, String codigo, String descricao, boolean confirmado,
                  boolean excluido, boolean temEvidencia, String auditoria) {}
    record Resultado(String processo, String disponibilidade, List<String> pendencias) {}

    private static final Set<String> PROTEGIDOS = Set.of("C06","C07","C08","C10","C12");
    private static final Pattern PREFIXO = Pattern.compile("^\\[(C1[012])\\]\\s+");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String destino(Evento e) {
        var m = PREFIXO.matcher(e.descricao());
        if (m.find()) {
            String alvo = m.group(1);
            if (alvo.equals("C11") ? e.codigo().equals("E03") : e.codigo().equals("E10")) return alvo;
        }
        if (!e.codigo().equals("E10") || !e.temEvidencia() || e.auditoria()==null) return "";
        try {
            var raiz = JSON.readTree(e.auditoria());
            if (raiz == null) return "";
            var itens = raiz.isArray() ? raiz : JSON.createArrayNode().add(raiz);
            for (var item : itens) {
                String alvo = item.path("statusNovo").asText("");
                if (!item.path("origemEventoId").asText("").isBlank()
                    && Set.of("C10","C12").contains(alvo)) return alvo;
            }
        } catch (JsonProcessingException ignorada) {
            // Auditoria inválida não comprova transição.
        }
        return "";
    }

    static Resultado consolidar(List<Evento> eventos, boolean inscrito, String disponibilidade) {
        String estado = inscrito ? "C01" : "C00";
        var abertas = new LinkedHashSet<String>();
        var ordem = Comparator.comparing(Evento::data, Comparator.nullsFirst(Comparator.naturalOrder()));
        for (var e : eventos.stream().filter(x -> !x.excluido()).sorted(ordem).toList()) {
            if ("E07".equals(e.codigo())) disponibilidade = "V02";
            if (!inscrito) continue;
            String alvo = destino(e);
            if (!alvo.isEmpty()) {
                estado = alvo;
                if (alvo.equals("C10")) abertas.clear();
                continue;
            }
            String nome = e.descricao().strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            switch (e.codigo()) {
                case "E01" -> { if (estado.equals("C01")) estado = "C02"; }
                case "E02" -> {
                    if (!PROTEGIDOS.contains(estado)) {
                        if (!e.confirmado()) abertas.add(nome);
                        if (!abertas.isEmpty()) estado = "C03";
                    }
                }
                case "E03" -> {
                    if (e.confirmado()) {
                        abertas.remove(nome);
                        if (estado.equals("C03") && abertas.isEmpty()) estado = "C04";
                    }
                }
                case "E04" -> {
                    if (!PROTEGIDOS.contains(estado) && abertas.isEmpty() && !estado.equals("C11"))
                        estado = "C05";
                }
                case "E05", "E06" -> {
                    estado = e.codigo().equals("E05") ? "C06" : "C07";
                    abertas.clear();
                }
            }
        }
        return new Resultado(estado, disponibilidade, PROTEGIDOS.contains(estado) ? List.of() : List.copyOf(abertas));
    }
}
