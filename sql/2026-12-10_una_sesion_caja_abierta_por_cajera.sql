CREATE UNIQUE INDEX IF NOT EXISTS uq_sesiones_caja_abierta_por
    ON public.sesiones_caja (abierta_por)
    WHERE esta_abierta;
