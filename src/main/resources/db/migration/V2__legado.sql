alter table candidatura add column id_vaga varchar(255);
alter table candidatura add column disponibilidade varchar(3);
alter table candidatura add column dados_origem text;
alter table candidatura add constraint chave_legado unique(titular,id_vaga);
create table evento (
 titular varchar(255) not null,
 id_evento varchar(255) not null,
 id_vaga varchar(255) not null,
 codigo varchar(3) not null,
 dados_origem text not null,
 primary key(titular,id_evento),
 foreign key(titular,id_vaga) references candidatura(titular,id_vaga)
);
