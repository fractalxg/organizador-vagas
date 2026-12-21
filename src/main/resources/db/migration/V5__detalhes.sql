alter table candidatura add column detalhes text;
create table anexo (
 id uuid primary key,
 vaga uuid not null references candidatura(id),
 nome varchar(255) not null,
 conteudo bytea not null
);
create table correcao (
 vaga uuid not null references candidatura(id),
 versao bigint not null,
 evento varchar(255) not null,
 descricao text not null,
 data varchar(40) not null,
 primary key (vaga,versao)
);
