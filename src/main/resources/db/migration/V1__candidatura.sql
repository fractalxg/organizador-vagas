create table candidatura (
 id uuid primary key,
 titular varchar(255) not null,
 empresa varchar(255) not null,
 cargo varchar(255) not null,
 status varchar(80) not null,
 versao bigint not null default 0
);
create index candidatura_titular_status on candidatura(titular,status);
