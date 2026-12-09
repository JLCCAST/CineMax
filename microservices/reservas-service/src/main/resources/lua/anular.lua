-- VentaAnulada: libera solo las retenciones marcadas con ese idCompra. Si el
-- evento llega repetido o tarde, una retención nueva del mismo usuario no se toca.
-- KEYS[1] retenidas:{funcion}:{email}, KEYS[2..] retencion:{funcion}:{butaca}
-- ARGV[1] idCompra, ARGV[2..] butacas. Devuelve las butacas liberadas.
local sufijo = '|' .. ARGV[1]
local liberadas = {}
for i = 2, #KEYS do
  local valor = redis.call('GET', KEYS[i])
  if valor and string.sub(valor, -#sufijo) == sufijo then
    redis.call('DEL', KEYS[i])
    redis.call('ZREM', KEYS[1], ARGV[i])
    table.insert(liberadas, ARGV[i])
  end
end
return liberadas
