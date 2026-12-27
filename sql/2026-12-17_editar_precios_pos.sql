BEGIN;

ALTER TABLE public.usuarios
    ADD COLUMN IF NOT EXISTS puede_editar_precios_pos boolean NOT NULL DEFAULT false;

ALTER TABLE public.items_venta
    ADD COLUMN IF NOT EXISTS precio_lista_cop numeric(14, 2),
    ADD COLUMN IF NOT EXISTS motivo_ajuste_precio varchar(200);

COMMIT;
