-- Base de datos local de Dictado (SQLite en el teléfono). Fechas en milisegundos UTC.

create table modos (
  id integer primary key,
  clave text not null unique,              -- 'limpio', 'correo'... o 'propio-<n>'
  nombre text not null,
  instrucciones text not null default '',  -- vacío = sin IA (sólo reglas)
  usa_ia integer not null default 1 check (usa_ia in (0, 1)),
  predeterminado integer not null default 0 check (predeterminado in (0, 1)),
  orden integer not null default 0,
  creado_en integer not null,
  actualizado_en integer not null
);

create table dictados (
  id integer primary key,
  creado_en integer not null,
  texto_crudo text not null,
  texto_final text not null,
  modo_clave text not null,                -- se guarda la clave, no el id: el historial sobrevive si se borra el modo
  idioma text not null,
  app_origen text,                         -- paquete de la app donde se dictó (null = pantalla de ensayo)
  duracion_ms integer not null default 0
);
create index dictados_fecha on dictados (creado_en desc);

create table modo_por_app (
  paquete text primary key,
  modo_clave text not null,
  actualizado_en integer not null
);

create table terminos (
  id integer primary key,
  escrito text not null,                   -- cómo debe escribirse: "Kubernetes"
  dicho text,                              -- opcional, lo que Whisper suele oír: "cuberneti"
  creado_en integer not null
);
create unique index terminos_escrito on terminos (escrito collate nocase);
