# Candidaturas pessoais

Base de estudo em Java 21, Spring Boot MVC, Spring Security, JDBC e Flyway.
Com Maven 3.9 e JDK 21, execute `mvn test`. O teste roda com H2, Flyway e um decodificador JWT simulado.

## Configuração para desenvolvimento

Use um banco PostgreSQL vazio de desenvolvimento, por exemplo uma branch isolada no Neon.
Defina no ambiente do processo (mantenha segredos fora do Git):

- DB_URL no formato jdbc:postgresql://HOST/BANCO?sslmode=verify-full
- DB_USER e DB_PASSWORD do banco. Use conexão direta para a migração Flyway executada ao iniciar.
- JWT_ISSUER com a URL do emissor OIDC que publica chaves e emite access tokens JWT para a API.
- JWT_AUDIENCE com o identificador da API configurado no emissor.

Execute `mvn spring-boot:run`. O banco começa vazio. Para teste manual em desenvolvimento, substitua SUB pelo identificador do usuário de teste:

```sql
insert into candidatura(id,titular,empresa,cargo,status)
values(gen_random_uuid(),'SUB','Exemplo','Dev','C01');
```

## Contrato Android

Envie Authorization: Bearer TOKEN. Planeje Authorization Code com PKCE e navegador do sistema.
O provedor deve atribuir um sub estável por usuário no mesmo emissor entre clientes e restringir escopos por cliente. O login Google pode ser federado pelo provedor. Não use ID tokens como tokens da API.

| Método e caminho | Escopo | Retorno |
|---|---|---|
| GET /api/v1/candidaturas | vagas:ler | lista com id, empresa, cargo, status e versao |
| GET /api/v1/analises/resumo | analises:ler | lista de status e quantidade |
| PATCH /api/v1/candidaturas/{id} | vagas:editar | 204 |

Envie JSON `{"status":"C05","versao":0}` com a versão lida. A versão aumenta em um. Em 409 recarregue a lista e confirme a edição. O mesmo erro cobre IDs inacessíveis. Não há cadastro nem exclusão.

## Integrações pendentes

1. Validar campos, status e gatilhos do script. Adicionar UUID estável por candidatura e testar em cópia. Enquanto o Sheets controlar gravações, não liberar PATCH em produção.
2. Importar por titular e UUID, comparar totais e reconciliar alterações. Antes de ativar edições, direcionar o cadastro legado a um serviço autenticado no backend e manter a planilha como projeção. Evitar duas fontes independentes de escrita.
3. Para Muse, implementar no Spring AI um servidor MCP remoto com ferramenta resumo_candidaturas, via HTTPS e Streamable HTTP se suportado pelo cliente. Validar OAuth delegado, audiência e escopo analises:ler. Nunca aceitar titular como argumento da ferramenta. Confirmar descoberta, tools/list e tools/call no cliente real.
4. Antes de publicar, testar com PostgreSQL e emissor reais, limitar acesso inicial à conta pessoal no provedor e verificar isolamento com duas contas.

## Planilha do Drive
O modelo de referência é candidatura_vagas. A API usa status C00 a C12 e disponibilidade V00 a V02. A V2 prepara a chave legada por conta e a tabela de eventos. O PATCH ainda não cria eventos nem sincroniza com Sheets. Não habilite edição sobre dados reais nesta fase.

Para gerar um painel agregado offline com uma exportação XLSX, use Python 3 em ambiente virtual, execute `pip install -r tools/requirements.txt` e `python tools/painel.py arquivo.xlsx`. Abra painel.html. O comando substitui o painel anterior. As três abas precisam manter os nomes e a ordem das colunas. O painel conta todos os eventos, inclusive eventuais inativos. Não importa dados para o banco.

## GET /api/v1/analises/processos
Exige analises:ler. Classificação do status atual por titular. Consideramos ativos C01 a C05 e C11. C00 fica fora das taxas. C06 agrupa proposta e aprovação. C07 indica reprovação, C08 desistência, C10 encerramento pela empresa e C12 acompanhamento separado. C09 e códigos desconhecidos ficam indefinidos. V02 não altera a classificação. A API não deduz avanço por E01 nem calcula taxas históricas. A classificação ainda precisa ser comparada com o Apps Script.

## Fluxo Git
Crie uma branch de trabalho a partir de develop com `git switch -c feature/nome develop`.
Abra um pull request para develop. Para liberar uma versão, abra outro de develop para main e use merge commit. Incorpore correções urgentes de main em develop.
O GitHub Actions executa os testes em pushes e pull requests nas duas branches. Após a primeira execução, se o plano permitir, proteja main exigindo pull request e o check backend, sem exigir aprovação de terceiros para trabalho individual. Bloqueie force push e exclusão.
O deploy é independente. Reserve bancos e credenciais separados para desenvolvimento e produção.

## Revisão do Apps Script
PATCH direto retorna 403 por padrão. A opção vagas.edicao-direta=true é exclusiva dos testes com dados fictícios. Historico.consolidar reproduz a leitura cronológica para uma vaga, ainda sem ligação ao banco. O prefixo [C10], [C11] ou [C12] seguido de espaço foi inferido do formato de gravação de addEvento porque o Docs converteu parte da expressão em equação.

Para a integração, importar a coluna Candidatura Realizada e exigir SIM na contagem de ativos. A consulta atual considera só o código. Preservar ordem das linhas em empates de data. Separar confirmação inicial (E08) de eventos posteriores. Conferir versão, titular, evidências e duplicidade antes de inserir evento e atualizar o resumo na mesma transação. A exclusão lógica deve manter a auditoria. Ampliar empresa e cargo de 255 para 500 antes da importação para acomodar o limite do legado.

## Carga inicial assistida do Sheets
Use uma instância local do Spring conectada exclusivamente ao banco de desenvolvimento. No Neon, use o host direto da branch development com TLS, banco neondb e as variáveis acima. O Flyway cria as tabelas ao iniciar. Nunca use dados reais no CI. Para produção reserve credenciais próprias e uma instância separada.

O operador precisa de Python 3, SHEET_ID, SHEETS_TOKEN (access token OAuth de leitura do Sheets) e VAGAS_TOKEN (access token da API com escopo vagas:importar). Injete os valores no ambiente apenas durante o uso. Execute `python tools/importar.py` para conferir a prévia. Execute `python tools/importar.py --confirmar` para ler novamente e confirmar o lote exibido. O script só lê o Google e envia os dados ao servidor local na porta 8080. Não salve tokens no repositório.

POST /api/v1/importacoes recebe vagas e eventos como matrizes de strings sem cabeçalho, nas ordens A:V e A:L de tools/modelo.json. A confirmação exige ?confirmar=true. O total novos soma vagas e eventos. Repetições idênticas são ignoradas, alterações no mesmo ID retornam 409 e dados inválidos retornam 400. A transação preserva as linhas originais inclusive links e auditoria. A disponibilidade e o processo vêm da planilha. Inscrito falso é separado na análise de processos. Ainda não há sincronização contínua, download de anexos ou reprocessamento automático de eventos. Use uma cópia estável da planilha.

## Painel Trilha

Abra src/main/resources/static/index.html como arquivo local para usar dados fictícios. A interface é somente leitura. A aplicação serve a mesma página em / com o perfil google. Antes do login, a demonstração aparece identificada. Após o login, uma conta sem vínculo recebe lista vazia.

1. Em um cliente OAuth web no Google Cloud, cadastre http://localhost:8080/login/oauth2/code/google para testes locais. Em produção, use a origem HTTPS correspondente e SERVER_SERVLET_SESSION_COOKIE_SECURE=true.
2. Defina SPRING_PROFILES_ACTIVE=google, GOOGLE_CLIENT_ID e GOOGLE_CLIENT_SECRET além das variáveis de banco e JWT. Execute mvn spring-boot:run somente em um banco autorizado para migrações persistentes. O Flyway aplicará inclusive V4.
3. O administrador verifica os dois identificadores e associa o sub estável do Google ao titular (sub do emissor da API) na tabela conta_google. Cada vínculo é único. Nunca associe por coincidência de email. Sem vínculo a sessão não dá acesso às vagas.
4. /painel/dados usa sessão OIDC e o logout exige POST com CSRF. A API /api/v1 continua separada, com Bearer JWT. O login pede openid e email. Não concede acesso ao Sheets.

Os testes usam identidade simulada. A validação final exige cliente Google real e uma base de desenvolvimento vinculada.

## Cadastro e histórico web
O painel agora permite cadastrar empresa e cargo, consultar o histórico e confirmar a candidatura de vagas criadas pelo site. A confirmação grava E08 e atualiza a versão na mesma transação. Essa operação registra uma inscrição já feita pelo usuário. Não envia currículos. A demonstração mantém alterações em memória. Itens importados continuam em consulta e os cadastros web não voltam à planilha.

Na primeira inicialização exclusivamente na branch Neon development já provisionada manualmente com os scripts V1 a V4, confira o destino e o esquema e use SPRING_PROFILES_ACTIVE=google,baseline-v4 para registrar o ponto inicial do Flyway. Depois use apenas google. Nunca ative baseline-v4 em produção, em um banco diferente ou sem verificar a versão existente.

## Windows pessoal
Com JDK 21 ou 22 e Maven no PATH, abra Iniciar-Trilha.cmd. Aguarde a mensagem Started Aplicacao, acesse http://127.0.0.1:8080 e entre como local com a senha aleatória mostrada no terminal. Feche com Ctrl+C. A senha muda a cada execução. Não compartilhe a saída do terminal. O arquivo H2 em %USERPROFILE%\\.trilha é independente do Neon e não é criptografado pela aplicação. Proteja o usuário do Windows. Para backup, copie a pasta com o aplicativo parado. Após atualizar o código, use mvn clean package antes de iniciar. O perfil desktop é exclusivo, sem Google, JWT ou acesso externo. Nunca publique esse perfil por túnel.

Para importar um lote privado do formato da API no banco desktop, coloque carga.json em %USERPROFILE%\.trilha e execute java -jar target/vagas-0.5.0.jar --spring.profiles.active=desktop --importar-local. O servidor encerra após a carga. Não guarde o JSON no repositório.

## Histórico na versão 0.3.0
Em Histórico, escolha Registrar evento. Notas (E08) e encerramento do anúncio (E07) preservam o processo. Convite (E04) muda a etapa para entrevista. Proposta (E05) e reprovação (E06) exigem evidência textual ou link. Os registros importados podem receber esses eventos no banco do painel, sem sincronização com a planilha. O registro é permanente. A versão não inclui edição de eventos nem envio de arquivos.

## Versão 0.3.0
Feche a versão anterior antes de abrir Iniciar-Trilha.cmd. O atalho cria uma cópia local antes-0.3.0.mv.db antes da primeira migração de uma base existente e confere o hash. Esse backup não acompanha alterações posteriores.
Em Detalhes e histórico, edite os dados, registre uma próxima ação e prazo ou anexe um PDF, PNG, JPEG ou TXT de até 10 MiB por envio. Cada envio grava o arquivo no banco da aplicação. Links importados continuam externos. A correção de descrição preserva o evento, sua etapa e as versões anteriores. As alterações locais não atualizam o Google Sheets.

## Análises e prazos na versão 0.4.0

O botão Análises e prazos usa GET /painel/analises com a sessão atual. Os totais cobrem toda a conta, independentemente da busca na lista. Incluem inscrições confirmadas com código diferente de C00. Uma inscrição entra uma vez em cada indicador aplicável. Retorno considera o SIM legado, entrevista, proposta, etapa liberada, reprovação ou pedido de informação. E01 isolado não soma retorno. O indicador do legado pode incluir respostas automáticas. Os marcos são independentes. Eventos excluídos são ignorados, mas as marcações vigentes da ficha são preservadas.

A série mensal usa a data de inscrição importada ou o evento E08 de confirmação, com instantes convertidos para São Paulo. O ranking conta menções em descrições por um vocabulário fixo, inclusive vagas sem candidatura. A agenda inclui os prazos das fichas, mesmo em processos encerrados. Clique no prazo para abrir a vaga.

O modo desktop não escreve no Sheets. A importação cria uma cópia, sem conciliação automática de alterações. O Apps Script continua trabalhando sobre a planilha. Não use uma nova importação como forma de sincronizar edições.

## 0.6.0 · Google Sheets no desktop

O modo inicial é manual. No Windows, abra Google Sheets, confira o destino e escolha **Ativar sincronização automática**. Autorize o acesso offline. O Trilha sincroniza ao iniciar, depois de salvar e a cada 60 segundos enquanto o servidor estiver aberto, inclusive após logout. Para parar, use **Desativar sincronização automática**. Isso apaga a autorização persistente local. Para revogar o acesso também no Google, use as permissões da conta.

O arquivo automatico.dpapi é protegido pela conta Windows e vinculado à planilha e ao cliente OAuth. Em modo de teste o Google pode exigir nova autorização após sete dias. A pasta .trilha/backups mantém as últimas 20 prévias automáticas com dados pessoais em JSON sem criptografia. Proteja seu perfil. As mudanças locais persistem no banco durante falhas de rede. Conflitos e exclusões ficam bloqueados até correção manual nas fontes. Não altere IDs. Não use dois servidores simultaneamente.

Configuração e alternativa manual
1. Ative Google Sheets API no projeto do Google Cloud. Configure Google Auth Platform (público externo em teste com seu email como usuário de teste, se aplicável). Em Clientes crie um cliente OAuth **Aplicativo para computador**, com escopo https://www.googleapis.com/auth/spreadsheets. O escopo permite ler e editar planilhas da conta. A aplicação usa o ID indicado no próximo passo.
2. Guarde o JSON baixado como %USERPROFILE%\.trilha\google.json. Crie planilha.txt na mesma pasta contendo apenas o ID do arquivo, sem aspas, em UTF-8 sem BOM. Mantenha o destino fixo para cada banco local. Não envie esses arquivos ao Git. A conexão exige o atalho padrão, http://127.0.0.1:8080 e autorização pelo navegador. No modo manual o token fica na sessão, sem renovação automática. Saia para encerrar a sessão.
3. Entre no Trilha e abra Google Sheets, Conectar Google e Gerar prévia. Confira o destino, compare as linhas e selecione as vagas desejadas. Uma seleção inclui a ficha e todos os eventos correspondentes. Clique em Aplicar seleção e confirme. Não edite a planilha ou o legado durante o envio. Se o token expirar, conecte novamente.
4. A prévia vence em cinco minutos. O servidor relê ambas as bases antes de aplicar e recusa prévias antigas. A leitura e a escrita na API Google são chamadas distintas. Uma edição concorrente nesse intervalo ainda pode conflitar. Se houver falha de rede, gere nova prévia antes de tentar novamente. Conciliar registra que ambos os lados já estão iguais.

A versão usa Página1 A:V e Histórico A:L, cabeçalhos fixos e IDs estáveis. Não propaga exclusões físicas. Divergência simultânea, ausência de um registro já importado ou possível duplicidade exigem revisão manual. Datas são exportadas como texto e novas vagas do PC mantêm seu UUID. Alterações são enviadas como valores RAW e não disparam onEdit. Evite fórmulas nas células editáveis. A ficha enviada reflete o processo local, sem reproduzir todas as automações do Apps Script. Anexos e revisões locais não são enviados. A ordenação e os códigos do histórico permanecem relevantes. Na primeira configuração, confira os registros com atenção.

## 0.7.0 · Dashboard e atualização no desktop

Abra o atalho na raiz do repositório. O Spring serve a interface de src/main/resources/static com prioridade sobre o JAR. Após salvar mudanças em HTML, CSS ou JavaScript, pressione F5. Mudanças em Java e na configuração ainda precisam de compilação e reinício. O botão Atualizar solicita uma sincronização quando o modo automático está ativo. O dashboard agrupa as inscrições pela data de candidatura. As taxas usam todas as inscrições do período como denominador. Agenda, tecnologias e série mensal continuam globais.

## 0.8 e 0.9 · Trilha para Windows

A distribuição 0.9.0 inclui as duas etapas. Em %USERPROFILE%\.trilha, salve o cliente OAuth desktop em google.json e o e-mail do proprietário em titular.txt (UTF-8 sem BOM). O login OpenID Connect exige e-mail verificado, compara o endereço autorizado e vincula a sessão à base local. Use http://127.0.0.1:8080/ para preservar o cookie de sessão. A autorização da planilha continua independente. Não compartilhe a conta Windows nem seus arquivos. Em emergência, com o servidor parado, execute Iniciar-Trilha.cmd offline para acesso por senha efêmera no terminal. Esse modo usa login local e não desliga a sincronização Google.

Execute Instalar-Inicio.ps1 para criar o atalho Trilha em shell:startup. Remova esse atalho para desabilitar o início automático. O servidor usa javaw e registra a inicialização em .trilha/trilha.log. O atalho da área de trabalho também abre o navegador. Use Configurações e lixeira para encerrar o servidor. Sair encerra somente a sessão.

A lixeira pausa a sincronização individual, mantém o histórico e preserva o registro remoto. Restaurar libera a sincronização. Compromissos e metas são locais. O ZIP em .trilha/copias é um backup H2 sem criptografia, não inclui credenciais nem configurações externas. Para recuperar, encerre o servidor, guarde o banco atual separado e extraia vagas.mv.db na pasta .trilha. Pause a sincronização antes de recuperar dados antigos e revise diferenças antes de reativar.

No dashboard, os indicadores do topo seguem o mês escolhido. As demais análises usam todas as vagas ativas fora da lixeira. A média em dias corridos usa o primeiro retorno datado (planilha ou eventos E02, E04, E05, E06 e E09) com datas válidas desde a inscrição até hoje. O calendário soma prazos e compromissos manuais. Os limites de espera são cumulativos. O ranking mostra a amostra por empresa. A meta inicial de 5 inscrições por semana pode ser alterada.

## 0.9.1 · Revisão do legado

A tela Vagas tem lista e Kanban com quatro datas. A seleção de período é inclusiva e descarta vagas sem a data selecionada somente quando há limite inicial ou final. O Dashboard ocupa a aba #dashboard. A engrenagem reúne tema, atualização, planilha, Drive, backup e lixeira.

### Histórico e evidências

A ficha aceita E01 a E10 e mostra origem, situação, prazos, auditoria, anexos e correções locais. E02 abre uma etapa, E03 conclui a etapa escolhida e E04 registra a entrevista sem atropelar etapas pendentes. E07 isolado encerra o anúncio. Ao escolher também C10, gera E10 com referência ao E07. C11 exige entrevista registrada. E05, E06, E10 e transições explícitas exigem prova no Trilha. A validação de evidência é mais estrita que a do Apps Script. Até dez URLs HTTP(S), cinco arquivos e 10 MB por evento. Cada arquivo pode ter até 5 MB em PNG, JPEG, GIF, WebP, PDF ou TXT.

### Ativação no Windows

Ative a API Google Drive no projeto do cliente usado pelo Trilha. Configure o ID da pasta privada do Apps Script em %USERPROFILE%\.trilha\\evidencias.txt, além de planilha.txt. Use Configurações → Google Sheets → Autorizar Sheets e Drive. A autorização automática anterior do Sheets sozinha não concede acesso ao Drive. A opção pede o escopo amplo drive para a pasta preexistente criada pelo script. A implementação restringe os envios à pasta privada Organizador de Vagas - Evidências do proprietário e não altera permissões de compartilhamento. Revogue o acesso na conta Google para invalidar a autorização no provedor.

Novos anexos entram na fila por evento. Anexar arquivo na ficha gera E08. Para um arquivo antigo sem evento, escolha Sincronizar este arquivo com o Drive. O evento aguarda todos os links antes da sincronização da vaga. O app reserva um ID remoto por arquivo para repetir transferências interrompidas. A coluna F de Histórico recebe um link por linha. Os arquivos vinculados pelo script podem ser abertos por link e são copiados para o banco quando o formato, o tamanho e a pasta forem compatíveis. É preciso que a sincronização automática esteja ativa. A exclusão de arquivos não se propaga. A cópia no banco e os backups são locais e sem criptografia própria. A transferência de um arquivo ao Drive e a alteração de uma linha no Sheets são operações separadas. Uma falha ou um conflito pode deixar um arquivo na pasta antes da publicação do link.

### Diferenças em relação ao script

A lixeira preserva a vaga original e a correção de texto mantém o evento original. A remoção de eventos e a edição retroativa com recálculo integral do histórico continuam no legado. A exportação nativa para Excel segue disponível pela planilha. As automações de onEdit não são executadas por gravações da API. Compromissos e metas permanecem locais. O acesso do aplicativo Kotlin e do Muse está fora desta revisão.

## 0.9.2 · Dashboard, currículo e histórico

A entrada padrão é o Dashboard. As abas também abrem por #vagas, #dashboard e #curriculo. O período filtra os indicadores superiores, mediana, espera e retornos por tecnologia. Contagens de propostas com entrevista consideram coexistência das etapas, sem inferir causalidade. E01 isolado não conta como retorno seletivo. A leitura de respostas externas depende da qualidade dos registros lançados no legado.

Na aba Currículo, selecione um PDF com texto (até 20 páginas), DOCX ou TXT de até 5 MB, ou cole o texto. Confira a extração. O arquivo não é enviado ao servidor, ao Drive ou a serviços de IA. O conteúdo fica na página e é descartado ao recarregar ou sair. O navegador pode realizar processamento próprio conforme as configurações do usuário. Em “Comparar todas as vagas”, o servidor entrega ao navegador somente os identificadores e descrições da conta, sem a lixeira. Textos vazios ou sem termos reconhecidos ficam fora do ranking. O cálculo divide os termos identificados na descrição e no currículo pelos termos distintos reconhecidos na descrição. Não há previsão de aprovação, interpretação de negações ou verificação automática da experiência. PDF digitalizado exige transcrição ou OCR externo.

Referências consultadas para orientar a interpretação e a conferência do texto:
- [Greenhouse sobre falhas na extração](https://support.greenhouse.io/hc/en-us/articles/200989175-Unsuccessful-resume-parse)
- [Gupy sobre experiências relevantes para o currículo](https://www.gupy.io/blog-do-emprego/boas-praticas-curriculo-gupy)

Dependências do navegador distribuídas em static/painel/ats, verificadas por SHA-512 contra o registro npm, com licenças incluídas: pdfjs-dist 5.4.624 (build/pdf.min.mjs e build/pdf.worker.min.mjs) e fflate 0.8.2 (esm/browser.js). Sem CDN.

Na ficha expandida, Editar altera descrição, links, prazo e próxima ação. Excluir marca EXCLUÍDO, preserva o registro e os arquivos e escreve a auditoria. O servidor recalcula as etapas ativas pela ordem dos eventos, preservando os estados finais e C11 já classificados. Eventos com anexos pendentes e remoção de transições que sustentam o estado atual ficam bloqueados. As alterações no histórico seguem a sincronização escolhida. A API escreve somente as células de edição no registro do mesmo ID. Essas funções substituem as limitações documentadas para a 0.9.1.

## 1.0.0 · Integrações locais

O perfil desktop continua em http://127.0.0.1:8080. Em Configurações → API local · Kotlin e Muse, gere um token por perfil. Envie apenas no cabeçalho Authorization com o prefixo Bearer. Cada emissão invalida o token anterior do mesmo perfil. A validade é uma hora, inclusive após logout do site. Revogue no painel ou reinicie o servidor para invalidar os tokens. Evite enviar tokens por mensagens, registrá-los em logs ou guardar no código. O endereço 127.0.0.1 no celular identifica o próprio celular. Para testes via USB no seu Android autorizado, o encaminhamento local adb reverse tcp:8080 tcp:8080 pode ser usado enquanto conectado. Não publique a porta ou o painel.

A documentação autenticada fica em /painel/api/swagger e o contrato em /painel/api/openapi.json. A interface do Swagger executa apenas consultas. O perfil Kotlin consulta /api/v1/vagas, /api/v1/vagas/{id}, /api/v1/agenda e as análises. Para PATCH use a versão recebida e o conjunto completo de campos. Em 409 consulte novamente antes de editar. As edições passam pelas regras e pela sincronização do painel. Cadastro, exclusão e mudança direta do status permanecem bloqueados.

Ambos os perfis consultam /api/v1/analises/{indicadores,processos,resumo,tecnologias}. O perfil Muse recebe apenas dados agregados. O servidor MCP em POST /mcp implementa JSON-RPC sem sessão, com respostas JSON, initialize, ping, tools/list e tools/call (indicadores e tecnologias). Não há publicação HTTPS, chat embutido ou conexão automática com serviços externos. O Muse remoto precisa de uma integração que consiga alcançar o servidor com segurança. O botão Preparar pergunta para o Muse monta um texto local revisável com totais, série mensal e tecnologias. O envio é manual.
