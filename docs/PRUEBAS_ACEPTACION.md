# PaqRap — Pruebas de aceptación

Versión legible del *Catálogo de Pruebas de Aceptación* (CPA v01, 22/10/2026, grupo EQ8H), con el mismo contenido
reorganizado para la presentación al cliente. El catálogo cubre **31 requisitos funcionales** con **105 casos de prueba**
derivados por **clases de equivalencia** y **valores límite**.

- **CEV**: clase de equivalencia válida (el sistema debe aceptar o procesar).
- **CEI**: clase de equivalencia inválida (el sistema debe rechazar o ignorar).
- **VL**: valor límite (borde de una clase).
- **Estado**: todos los casos nacen *Pendiente*; un requisito se acepta cuando todos sus casos están *Aprobados*.

## 1. Estrategia

1. Identificar las entradas y reglas de cada requisito.
2. Dividir cada entrada en clases válidas e inválidas.
3. Definir al menos un caso por clase; las clases inválidas se prueban de una en una para aislar el defecto.
4. Añadir casos de valor límite en los bordes numéricos, temporales o de capacidad.

**Entorno.** Sistema desplegado en el laboratorio y usado desde un navegador. Parámetros: auto 24 paq. / 40 km/h /
S/ 8.00 por km; moto 8 / 25 / S/ 6.00; bicicleta 4 / 12 / S/ 3.00. Plazos: regular 36 h; priorizado 4, 8, 12 o 18 h.
Mapa X 0–70, Y 0–50. Almacén central con inventario ilimitado y dos intermedios de 1 000 unidades (recarga 23:59:59).
Servicio en destino 1 h. Turnos 07:00, 15:00 y 23:00. Simulación 5D de 30 a 60 min.

**Supuestos por confirmar.** S-01: en estado «planificado» la cantidad sí se puede modificar (RF-019 solo bloquea «en
ruta»). S-02: los rangos de semáforo son umbrales sobre el tiempo restante hasta el plazo. S-03: el umbral U de riesgo
(RF-012) es el vigente en la configuración. S-04: coordenadas X 0–70 e Y 0–50; falta confirmar si la malla es 70×50 o 71×51.

## 2. Cobertura

| Bloque | Requisitos | Casos |
| --- | --- | --- |
| Registro y Gestión de Pedidos | 13 | 49 |
| Planificador | 12 | 38 |
| Visualizador (Mapa) | 6 | 18 |
| **Total** | **31** | **105** |

| RF | Requisito | Casos | N.º |
| --- | --- | --- | --- |
| RF-001 | Registro de pedido | CP-001 a 003 | 3 |
| RF-004 | Validación de cantidad | CP-004 a 007 | 4 |
| RF-005 | Selección de nivel de prioridad | CP-008 a 012 | 5 |
| RF-006 | Cálculo de plazo límite | CP-013 a 015 | 3 |
| RF-007 | Registro de datos de destino | CP-016 a 021 | 6 |
| RF-008 | Consulta de estado de pedido | CP-022 a 024 | 3 |
| RF-009 | Estado a «planificado» | CP-025 a 027 | 3 |
| RF-010 | Estado a «en ruta» | CP-028 a 030 | 3 |
| RF-011 | Estado a «entregado» | CP-031 a 033 | 3 |
| RF-012 | Marca de riesgo de incumplimiento | CP-034 a 038 | 5 |
| RF-018 | Exposición de pedidos pendientes | CP-039 a 041 | 3 |
| RF-019 | Bloqueo de modificación en ruta | CP-042 a 045 | 4 |
| RF-023 | Código de estado visual del pedido | CP-046 a 049 | 4 |
| RF-026 | Capacidad del vehículo | CP-050 a 053 | 4 |
| RF-029 | Costo y velocidad por tipo de vehículo | CP-054 a 057 | 4 |
| RF-030 | Indicador de disponibilidad | CP-058 a 059 | 2 |
| RF-031 | Asignación de pedidos a vehículos | CP-060 a 062 | 3 |
| RF-035 | Registro de averías | CP-063 a 065 | 3 |
| RF-037 | Re-planificación | CP-066 a 068 | 3 |
| RF-039 | Detención de simulación | CP-069 a 071 | 3 |
| RF-040 | Inhabilitación de vehículo | CP-072 a 074 | 3 |
| RF-044 | Estimación de costo del plan | CP-075 a 078 | 4 |
| RF-047 | Simulaciones 5D | CP-079 a 083 | 5 |
| RF-049 | Operación día a día | CP-084 a 085 | 2 |
| RF-050 | Simulación de colapso logístico | CP-086 a 087 | 2 |
| RF-057 | Indicador visual de semáforo | CP-088 a 091 | 4 |
| RF-063 | Reloj del sistema | CP-092 a 095 | 4 |
| RF-066 | Selector de modo operativo | CP-096 a 099 | 4 |
| RF-067 | Inicialización de Simulación 5D | CP-100 a 101 | 2 |
| RF-068 | Prohibición de controles de velocidad | CP-102 a 103 | 2 |
| RF-072 | Acceso web concurrente | CP-104 a 105 | 2 |

## 3. Casos de prueba

### 3.1 Registro y Gestión de Pedidos

| ID | RF | Téc. | Entrada y pasos | Resultado esperado |
| --- | --- | --- | --- | --- |
| CP-001 | RF-001 | CEV | Registrar pedido regular, cantidad 5, destino (31,14). | Se registra en estado «pendiente». |
| CP-002 | RF-001 | CEV | Registrar pedido priorizado nivel 4 h, cantidad 2, destino (10,20). | Se registra el pedido priorizado. |
| CP-003 | RF-001 | CEI | Registrar sin seleccionar tipo de entrega (cantidad 5, destino (5,5)). | Se rechaza e indica que el tipo es obligatorio. |
| CP-004 | RF-004 | VL | Cantidad = 1. | Se acepta y registra. |
| CP-005 | RF-004 | VL | Cantidad = 0. | Se rechaza e indica que debe ser al menos 1. |
| CP-006 | RF-004 | CEI | Cantidad = −3. | Se rechaza; no se crea el pedido. |
| CP-007 | RF-004 | CEI | Cantidad = «abc». | Se rechaza e indica que debe ser un número entero. |
| CP-008 | RF-005 | VL | Pedido priorizado, nivel 4 h. | Plazo del pedido = 4 h. |
| CP-009 | RF-005 | VL | Pedido priorizado, nivel 18 h. | Plazo del pedido = 18 h. |
| CP-010 | RF-005 | CEV | Pedido priorizado, nivel 12 h (representa también 8 h). | Plazo del pedido = 12 h. |
| CP-011 | RF-005 | CEI | Nivel 6 h (fuera del conjunto permitido). | Se rechaza el valor (el selector no lo ofrece). |
| CP-012 | RF-005 | CEI | Pedido priorizado sin nivel; confirmar. | Se rechaza e indica que el nivel es obligatorio. |
| CP-013 | RF-006 | CEV | Regular, registro 01d08h00m. | Plazo límite 02d20h00m. |
| CP-014 | RF-006 | CEV | Priorizado 4 h, registro 01d10h30m. | Plazo límite 01d14h30m. |
| CP-015 | RF-006 | VL | Priorizado 18 h, registro 01d23h00m (cambio de día). | Plazo límite 02d17h00m. |
| CP-016 | RF-007 | CEV | Destino (35,25). | Se registra con el destino indicado. |
| CP-017 | RF-007 | VL | Destino (0,0). | Se acepta. |
| CP-018 | RF-007 | VL | Destino (70,50). | Se acepta. |
| CP-019 | RF-007 | CEI | Destino (71,25). | Se rechaza: fuera del mapa. |
| CP-020 | RF-007 | CEI | Destino (−1,25). | Se rechaza: fuera del mapa. |
| CP-021 | RF-007 | CEI | Destino (35,51). | Se rechaza: fuera del mapa. |
| CP-022 | RF-008 | CEV | Consultar el estado con el identificador de un pedido planificado. | Muestra «planificado». |
| CP-023 | RF-008 | CEI | Identificador que no corresponde a ningún pedido. | Informa que el pedido no existe; no muestra datos. |
| CP-024 | RF-008 | CEI | Identificador vacío. | Solicita ingresar un identificador. |
| CP-025 | RF-009 | CEV | Pedido «pendiente»; el planificador le asigna ruta y vehículo. | Pasa a «planificado». |
| CP-026 | RF-009 | CEI | Actualizar a «planificado» un pedido «en ruta». | Se rechaza; sigue «en ruta». |
| CP-027 | RF-009 | CEI | Actualizar a «planificado» un pedido «entregado». | Se rechaza; sigue «entregado». |
| CP-028 | RF-010 | CEV | Pedido «planificado»; el vehículo inicia su desplazamiento. | Pasa a «en ruta». |
| CP-029 | RF-010 | CEI | Actualizar a «en ruta» un pedido «pendiente» (sin ruta). | Se rechaza; sigue «pendiente». |
| CP-030 | RF-010 | CEI | Actualizar a «en ruta» un pedido «entregado». | Se rechaza; sigue «entregado». |
| CP-031 | RF-011 | CEV | Pedido «en ruta»; se completó el servicio en destino. | Pasa a «entregado». |
| CP-032 | RF-011 | CEI | Actualizar a «entregado» un pedido «pendiente». | Se rechaza; sigue «pendiente». |
| CP-033 | RF-011 | CEI | Actualizar a «entregado» un pedido «planificado». | Se rechaza; sigue «planificado». |
| CP-034 | RF-012 | CEV | Pedido pendiente con tiempo restante mayor que U. | No se marca «en riesgo». |
| CP-035 | RF-012 | VL | Pedido pendiente con tiempo restante igual a U. | No se marca (la regla exige restante < U). |
| CP-036 | RF-012 | VL | Pedido pendiente con tiempo restante U − 1 min. | Se marca «en riesgo». |
| CP-037 | RF-012 | CEV | Pedido en ruta con tiempo restante muy menor que U (p. ej. 10 min). | Se marca «en riesgo». |
| CP-038 | RF-012 | CEI | Pedido «entregado». | No se evalúa ni se marca. |
| CP-039 | RF-018 | CEV | Existen pedidos pendientes, en ruta y entregados; el planificador consulta los pendientes. | La lista contiene solo los «pendiente». |
| CP-040 | RF-018 | CEV | No existe ningún pedido pendiente. | Lista vacía, sin error. |
| CP-041 | RF-018 | CEV | Un pedido pendiente acaba de pasar a «planificado»; se repite la consulta. | Ya no figura en la lista. |
| CP-042 | RF-019 | CEV | Pedido «pendiente» con cantidad 5; modificar a 8. | Cantidad actualizada a 8. |
| CP-043 | RF-019 | CEV | Pedido «planificado» con cantidad 5 (S-01); modificar a 6. | Cantidad actualizada a 6. |
| CP-044 | RF-019 | CEI | Pedido «en ruta» con cantidad 5; modificar a 8 (aumento). | Se rechaza; la cantidad sigue en 5. |
| CP-045 | RF-019 | CEI | Pedido «en ruta» con cantidad 5; modificar a 2 (disminución). | Se rechaza; la cantidad sigue en 5. |
| CP-046 | RF-023 | CEV | Pedido cuyo tiempo restante cae en el rango verde. | Código verde. |
| CP-047 | RF-023 | CEV | Tiempo restante en el rango ámbar. | Código ámbar. |
| CP-048 | RF-023 | CEV | Tiempo restante en el rango rojo. | Código rojo. |
| CP-049 | RF-023 | CEV | Plazo ya vencido (tiempo restante negativo). | Código rojo. |

### 3.2 Planificador

| ID | RF | Téc. | Entrada y pasos | Resultado esperado |
| --- | --- | --- | --- | --- |
| CP-050 | RF-026 | CEV | Crear un vehículo tipo auto. | Capacidad máxima 24 paquetes. |
| CP-051 | RF-026 | CEV | Crear un vehículo tipo moto. | Capacidad máxima 8 paquetes. |
| CP-052 | RF-026 | CEV | Crear un vehículo tipo bicicleta. | Capacidad máxima 4 paquetes. |
| CP-053 | RF-026 | CEI | Crear un vehículo tipo «camión». | Se rechaza; el tipo no es válido. |
| CP-054 | RF-029 | CEV | Tipo auto: costo S/ 8.00 por km, velocidad 40 km/h. | Se guardan ambos valores. |
| CP-055 | RF-029 | CEV | Tipo bicicleta: costo S/ 3.00 por km, velocidad 12 km/h. | Se guardan ambos valores. |
| CP-056 | RF-029 | CEI | Tipo moto: costo = 0, velocidad 25 km/h. | Se rechaza; el costo debe ser mayor que cero. |
| CP-057 | RF-029 | CEI | Tipo moto: costo 6.00, velocidad = −10. | Se rechaza; la velocidad debe ser mayor que cero. |
| CP-058 | RF-030 | CEV | Conductor marcado como disponible; asignarle una ruta. | Se acepta la asignación. |
| CP-059 | RF-030 | CEI | Conductor en refrigerio (no disponible); asignarle una ruta. | Se rechaza e informa que no está disponible. |
| CP-060 | RF-031 | CEV | Una moto disponible (capacidad 8) y un pedido de 5 unidades. | El pedido se asigna a la moto. |
| CP-061 | RF-031 | VL | Moto disponible; pedidos pendientes que suman exactamente 8 unidades. | La moto recibe las 8 unidades. |
| CP-062 | RF-031 | VL | Moto disponible; pedidos de 5 y 4 unidades (total 9). | Se asignan 8 como máximo; el pedido restante no se asigna a esa moto. |
| CP-063 | RF-035 | CEV | Vehículo con ruta en curso; registrar una avería que impide completarla. | Se asocia la avería al vehículo y se marca su ruta para replanificar. |
| CP-064 | RF-035 | CEI | Registrar avería de un vehículo inexistente. | Se rechaza e indica que el vehículo no existe. |
| CP-065 | RF-035 | CEI | Registrar avería sin indicar el vehículo. | Se rechaza; el vehículo es obligatorio. |
| CP-066 | RF-037 | CEV | Avería de un vehículo en ruta con pedidos en riesgo. | Nuevo plan con las posiciones actuales; se reasignan los pedidos en riesgo. |
| CP-067 | RF-037 | CEV | Vehículo en ruta; se registra un bloqueo vial que cruza su camino. | Nuevo plan cuya ruta evita el bloqueo. |
| CP-068 | RF-037 | CEI | Operación normal, sin incidencias; esperar un intervalo. | No se genera plan nuevo; se mantiene el vigente. |
| CP-069 | RF-039 | CEV | Simulación en curso; todos los pedidos dentro de plazo. | La simulación continúa. |
| CP-070 | RF-039 | VL | Un pedido se entrega exactamente en su plazo límite. | No es incumplimiento; la simulación continúa. |
| CP-071 | RF-039 | VL | Un pedido se entrega 1 minuto después de su plazo límite. | El sistema detiene la simulación. |
| CP-072 | RF-040 | CEV | Vehículo operativo y pedidos pendientes; planificar. | El vehículo entra en el ruteo y puede recibir pedidos. |
| CP-073 | RF-040 | CEI | Vehículo con avería vigente; planificar. | Se excluye del ruteo; no recibe pedidos nuevos. |
| CP-074 | RF-040 | CEV | Vehículo cuyo tiempo de avería ya terminó; planificar. | Vuelve a considerarse en el ruteo. |
| CP-075 | RF-044 | CEV | Plan con una ruta de auto de 10 km. | Costo estimado S/ 80.00. |
| CP-076 | RF-044 | CEV | Plan con una ruta de moto de 15 km. | Costo estimado S/ 90.00. |
| CP-077 | RF-044 | CEV | Rutas: auto de 10 km y bicicleta de 10 km. | Costo estimado S/ 110.00. |
| CP-078 | RF-044 | VL | Plan con una ruta de 0 km. | Costo estimado S/ 0.00. |
| CP-079 | RF-047 | VL | Simulación 5D con duración 30 min. | Los 5 días se representan completos en 30 min. |
| CP-080 | RF-047 | VL | Duración 60 min. | Los 5 días se representan completos en 60 min. |
| CP-081 | RF-047 | CEV | Duración 45 min. | Los 5 días se representan completos en 45 min. |
| CP-082 | RF-047 | CEI | Duración 20 min. | Se rechaza (válido entre 30 y 60 min). |
| CP-083 | RF-047 | CEI | Duración 90 min. | Se rechaza (válido entre 30 y 60 min). |
| CP-084 | RF-049 | CEV | Modo Día a Día; observar el reloj durante 5 minutos. | El reloj avanza a la misma velocidad que el tiempo real. |
| CP-085 | RF-049 | CEV | Día a Día con vehículo disponible; registrar un pedido regular. | Se expone al planificador, que recibe pedido y vehículo. |
| CP-086 | RF-050 | CEV | Colapso iniciado con flujo creciente de pedidos; sin incumplimientos. | La simulación continúa. |
| CP-087 | RF-050 | CEV | Un pedido incumple su plazo. | La simulación se detiene y queda congelada. |

### 3.3 Visualizador (Mapa)

| ID | RF | Téc. | Entrada y pasos | Resultado esperado |
| --- | --- | --- | --- | --- |
| CP-088 | RF-057 | CEV | Vehículo en ruta cuyo pedido más urgente está en verde. | Ícono en verde. |
| CP-089 | RF-057 | CEV | Pedido más urgente en ámbar. | Ícono en ámbar. |
| CP-090 | RF-057 | CEV | Pedido más urgente en rojo. | Ícono en rojo. |
| CP-091 | RF-057 | CEV | Vehículo con pedidos en rango verde y otro en rojo. | Ícono en rojo (criticidad del más urgente). |
| CP-092 | RF-063 | CEV | Día a Día; comparar el reloj con uno externo. | Muestra el día y la hora reales. |
| CP-093 | RF-063 | CEV | Simulación 5D; observar el reloj varios minutos. | Muestra día y hora simulados y avanza más rápido que el real. |
| CP-094 | RF-063 | VL | Simulación; observar el cambio de día (23:59 a 00:00). | Pasa a 00:00 e incrementa el día en uno. |
| CP-095 | RF-063 | CEV | Mover y acercar el mapa; abrir y cerrar paneles. | El reloj permanece visible. |
| CP-096 | RF-066 | CEV | Seleccionar «Día a Día». | El sistema queda en modo Día a Día. |
| CP-097 | RF-066 | CEV | Seleccionar «Simulación 5D». | El sistema queda en modo Simulación 5D. |
| CP-098 | RF-066 | CEV | Seleccionar «Simulación de colapso». | El sistema queda en modo colapso. |
| CP-099 | RF-066 | CEI | Sin modo seleccionado, intentar iniciar. | No inicia y solicita seleccionar un modo. |
| CP-100 | RF-067 | CEV | Modo 5D seleccionado; usar el control de inicio. | La simulación inicia y el reloj simulado comienza a avanzar. |
| CP-101 | RF-067 | CEI | Simulación 5D en curso; intentar iniciarla de nuevo. | No se reinicia; la ejecución continúa. |
| CP-102 | RF-068 | CEV | Simulación 5D en ejecución; inspeccionar los controles. | No existen controles para acelerar, retroceder ni cambiar la velocidad. |
| CP-103 | RF-068 | CEV | Colapso en ejecución; inspeccionar los controles. | No existen controles de velocidad. |
| CP-104 | RF-072 | CEV | Ingresar al visualizador desde un navegador web. | El mapa y el reloj se cargan correctamente. |
| CP-105 | RF-072 | CEV | Ingresar desde dos o más dispositivos al mismo tiempo. | Todos ven el mapa y el reloj sin errores ni degradación. |

## 4. Estado de la verificación

Los 105 casos del catálogo siguen en estado *Pendiente* hasta que se ejecuten en el laboratorio. Mientras tanto, la
solución cuenta con **19 pruebas automatizadas** (`mvn test`, ≈ 10 s) que ejercitan la lógica en la que se apoyan varios
requisitos. Son una evidencia parcial y no reemplazan la ejecución del catálogo.

| Prueba automatizada | Qué comprueba | Casos del catálogo relacionados |
| --- | --- | --- |
| `SimulationEngineTest` · simulación 5D | Con `ventas.txt` y `bloqueo.txt`, los 76 pedidos de los 5 días se entregan sin atrasos y las unidades se mueven. | CP-081, CP-084, CP-093 |
| `SimulationEngineTest` · colapso | La corrida se detiene con el primer pedido fuera de plazo y queda en estado colapsada. | CP-069 a 071, CP-086, CP-087 |
| `SimulationEngineTest` · avería | Los pedidos de la unidad averiada vuelven a pendiente y los atienden otras unidades; la unidad averiada no recibe pedidos. | CP-063, CP-066, CP-072 a 074 |
| `SimulationEngineTest` · almacén | Envíos despachados y entregados de las últimas 4 h por almacén. | CP-039, CP-041 |
| `ConfiguracionCorridaTest` | Capacidades por defecto (24, 8 y 4), validación de rangos y reglas de avería configurables. | CP-050 a 052, CP-060 a 062 |
| `AStarGridRouterTest` | La distancia con bloqueos coincide con el camino construido en 3 000 casos aleatorios. | CP-067 |
| `ParadasComidaTest`, `HorarioComidasTest` | En el almuerzo (14:00–15:00) y la cena (19:00–20:00) ninguna unidad se mueve, descarga ni sale del almacén (5D completa y casos controlados); retoman al terminar cada parada; las ETA y el planificador suman esas horas; el snapshot informa la parada en curso o la próxima con su nombre. | — (RF-030, parcial) |
| `RendimientoMotorTest` | Tiempos del tick, del snapshot y del algoritmo con carga de colapso. | — |

## 5. Brechas conocidas frente al catálogo

Casos cuyo requisito aún no está implementado tal como lo describe el catálogo; conviene acordarlos con el cliente
antes de la ejecución:

| RF | Brecha |
| --- | --- |
| RF-019 | No existe la edición de la cantidad de un pedido registrado; por tanto, el bloqueo en ruta no tiene qué bloquear. |
| RF-029 | Costo por km y velocidad por tipo son los del enunciado y no se editan en el programa (sí la capacidad). |
| RF-030 | Se modelan el almuerzo (14:00–15:00) y la cena (19:00–20:00) de toda la flota (todas las unidades detenidas); no se modela la disponibilidad individual de cada conductor ni por turno. |
| RF-047 | La duración de la 5D la fija el servidor (160x, 45 min); el usuario no elige los minutos. |
| RF-008 / RF-009 / RF-010 / RF-011 | Los estados avanzan solos con el motor; no hay una acción manual de actualización que rechazar. |
| RF-012 | La marca de riesgo se expresa con el semáforo y el indicador de atraso; no hay un umbral U propio. |
