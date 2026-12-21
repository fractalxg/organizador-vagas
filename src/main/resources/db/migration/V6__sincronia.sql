create table sincronia (
 vaga uuid primary key references candidatura(id),
 versao bigint not null,
 origem text not null
);
alter table candidatura add column criada_local varchar(40);
