-- Agrégation de la série d'amorçage, avant la première observation en direct.
COPY (
    SELECT (EXTRACT(EPOCH FROM measured_at)::bigint / 300) AS slot,
        sum(power_w)::integer AS power_w,
        count(*) FILTER (WHERE occupied) AS occupied,
        round(avg(temperature)::numeric, 2) AS temperature,
        round(avg(lux)::numeric, 2) AS lux
    FROM measurement
    WHERE synthetic
    GROUP BY measured_at HAVING count(*) = 10
    ORDER BY measured_at
) TO STDOUT WITH CSV HEADER;
