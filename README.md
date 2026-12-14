# Ordis-lotus

**Ordis** es una app de Android que pone a Ordis, el cefalón de tu nave, flotando sobre Warframe como una burbuja. Le tocás, le preguntás lo que quieras del juego y te responde en castellano rioplatense, con datos de la wiki oficial y del estado del mundo en vivo.

> Proyecto de fans, sin afiliación con Digital Extremes. Warframe y Ordis son marcas de Digital Extremes.

## Qué hace (v0.12.4)

**v0.12.4:** limpieza interna: la API key se guarda cifrada con el Android Keystore, captura más estable al girar la pantalla, permiso de captura con la API nueva, versión real en el User-Agent y tests unitarios de la lógica pura. Versiones anteriores sumaron «Mirá Ordis» (captura), precios de warframe.market, modo Lotus y avisos en vivo.

**v0.7.1:** gritos con otro tono (más agudo y fuerte), la wiki encuentra nombres propios exactos (Brysko, armas exaltadas) y el tiempo de respuesta muestra «Google» cuando buscó en la web.

**Novedades v0.7.0:** se actualiza encima sin desinstalar (firma fija desde esta versión), micropausas al hablar (comas ~200 ms, puntos ~400 ms), preguntas con entonación de pregunta, nombres del juego en español y glosario de pronunciación ampliado, búsqueda de Google cuando la wiki no alcanza (sistema Tau y contenido nuevo), subtítulos por frase y pedido de "batería sin restricciones".

- **Burbuja flotante** que se dibuja encima de cualquier app (incluido el juego). La arrastrás y se pega al borde.
- **Panel de chat** compacto: tocás la burbuja, escribís la pregunta y Ordis contesta. Se cierra con ✕, con Atrás o tocando de nuevo la burbuja.
- **Cerebro**:
  - Busca en la wiki oficial ([wiki.warframe.com](https://wiki.warframe.com)) y usa las 1-2 páginas más relevantes como contexto.
  - Si la pregunta habla de cosas en vivo (Baro, fisuras, incursión/sortie, cacería de arconte, ciclos de Cetus/Vallis/Cambion, Nightwave, alertas, invasiones, Camino de Acero, Duviri), consulta [warframestat.us](https://api.warframestat.us/pc/?language=es).
  - Le pasa todo a **Google Gemini** (con tu propia API key gratuita) para armar la respuesta, con la personalidad de Ordis.
  - Si el dato no está en el contexto, Ordis te lo dice en lugar de inventar.
  - **Más rápido:** busca en la wiki directo con tus palabras (más un glosario español→inglés: catalizador, reactor, fisuras, incursión, Baro, arconte, Camino de Acero…) y consulta wiki y estado del mundo en paralelo. Sólo si no encuentra nada le pide a Gemini que traduzca la búsqueda.
- **Voz (gratis, del sistema):**
  - **Hablale:** mantené apretado 🎤 al lado de «Enviar», hablá y soltá; la pregunta se envía sola. Con un toque corto queda escuchando hasta que tocás 🎤 otra vez. Usa el reconocimiento de voz de Android (es-AR, o es-ES si no está).
  - **Ordis te contesta en voz alta** con el TTS del teléfono (tono un poco más agudo, sin clonar ninguna voz de DE). Botón «🔊 Voz» en el panel para activarla o silenciarla (queda guardado). Se calla al tocar 🎤, Limpiar, ✕ o Apagar.
  - En el chat las líneas *glitch* se ven en cursiva, sin asteriscos.
  - **Elegí la voz (v0.2.1):** en la app, sección «Voz de Ordis», hay una lista con todas las voces en español instaladas (las que necesitan internet dicen «(online)»). Elegí una y tocá **Probar**. Si no elegís ninguna, Ordis intenta usar una voz masculina de Google (se estima por el nombre de la voz, puede fallar según el teléfono).
  - **Velocidad y Tono:** dos barras (0.7 a 1.5, por defecto 1.0). Se guardan y se aplican en la próxima respuesta, sin reiniciar la burbuja. «Restablecer» vuelve todo a la voz automática y 1.0.
  - **Mejor pronunciación:** antes de leer, Ordis limpia el texto (sólo para la voz, el chat no cambia): junta los tartamudeos («S-sssiistemas» → «sistemas»), lee las MAYÚSCULAS como palabras normales, saca símbolos (#, /, |, ~…), lee «x2» como «por dos» y «%» como «por ciento», y usa un diccionario de nombres de Warframe (Grineer, Tenno, Orokin, Kuva, Steel Path, Prime…) escritos para que el TTS en español los diga bien. El diccionario está en `voice/Pronunciation.kt` y es fácil de ampliar.
  - **Efecto Ordis (robot) (v0.3.1):** en «Voz de Ordis» hay un interruptor (activado por defecto) y una barra «Intensidad» (0–100, por defecto 60). Con el efecto, cada oración se sintetiza a un audio temporal y se procesa en el teléfono (modulación en anillo, resonancia metálica corta, filtro de graves y limitador; a veces un pequeño *glitch* en las exclamaciones en MAYÚSCULAS) para sonar como un cefalón. Mientras suena una oración ya se prepara la siguiente; si algo falla, Ordis vuelve solo a la voz normal. «Probar» también usa el efecto.
  - Para más voces: **Ajustes → Sistema → Idiomas → Texto a voz (Google) → Instalar datos de voz → Español**, y después volvé a abrir Ordis.
- **Charla de Ordis (lore) (v0.4.0):** con la burbuja activa, Ordis te cuenta solo, cada 2 / 5 / 10 / 15 minutos (por defecto 5), un dato curioso de lore sacado de la wiki (Orokin, Zariman, Entrati, Sentients, facciones, cefalones, Warframes…). Aparece en el chat con 📜 y lo dice en voz alta si la voz está prendida; con el panel cerrado la burbuja late mientras habla. Espera si estás preguntando, si Ordis está hablando, si el micrófono escucha o si tocaste algo en el último minuto, y no repite los últimos 40 temas. Se activa/desactiva en la app (sección «Charla de Ordis»), donde también está «Contame algo ahora». Usa una sola llamada a Gemini por intervalo; si se alcanza el límite gratuito, espera el doble.

- **En el juego (v0.5.0):**
  - **Subtítulos:** mientras Ordis habla, lo que dice aparece abajo al centro de la pantalla, oración por oración y sincronizado con la voz (también con el efecto robot). Fondo oscuro semitransparente y no se puede tocar: los toques pasan al juego. Si la voz está apagada, la respuesta se muestra un rato según lo larga que sea. Se esconden con el panel abierto. En la app («En el juego») hay interruptor (prendido por defecto), tamaño Chico/Mediano/Grande/Enorme y «Probar subtítulos».
  - **Mantener la burbuja para hablarle:** mantené apretada la burbuja (~0,4 s, vibra), hablá y soltá: la pregunta se manda sin abrir el panel. Mientras escucha, la burbuja late con aro cian y el subtítulo muestra lo que va entendiendo. Toque corto sigue abriendo el panel; arrastrar sigue moviéndola.
  - **Ocultar a Ordis:** botón «Ocultar» en el panel. Modo **Fantasma** (por defecto): queda casi invisible en el mismo lugar, con una zona táctil más chica (44 dp); tocalo para que vuelva. Modo **Pestaña**: queda una tirita dorada finita pegada al borde real de la pantalla (también en horizontal, aunque ahí esté la cámara); tocala o arrastrala para sacarlo. Al girar la pantalla vuelve a su borde (v0.5.1). Empujar la burbuja más de la mitad fuera del borde también la deja como pestaña. En los dos modos, mantener apretado sigue sirviendo para hablarle.

- **Avisos en vivo (v0.6.0):** con la burbuja activa, Ordis revisa [warframestat.us](https://warframestat.us) cada 10 minutos y avisa lo nuevo con voz, subtítulo y 📡 en el chat: llegada de Baro, alertas (con recompensa), invasiones con buenas recompensas, rotación de Teshin, caza de arcontes, eventos, noche en las Llanuras y (opcional) fisuras del Camino de Acero. Ej.: «Operador, alerta nueva hace 2 minutos en Cambria: Defensa contra Grineer, recompensa Componente de sistemas sintientes». Espera a que no estés escribiendo ni hablándole, deja 90 s entre cosas que dice solo (no se pisa con el lore), dice como mucho 3 avisos juntos y no repite. No usa Gemini. La primera vez sólo memoriza lo que ya estaba activo.
  - **Recordatorio de reinicio:** cada 2 h (o 1 / 4 h) avisa cuánto falta para el reinicio diario (00:00 UTC) y, si falta menos de un día, también el semanal.

## Instalación

1. En el celu, abrí este enlace y descargá el APK:
   **https://github.com/RIMU-PIXEL/Ordis-lotus/releases/download/latest/app-debug.apk**
   (o entrá a la sección [Releases](https://github.com/RIMU-PIXEL/Ordis-lotus/releases) → `latest`).
2. Abrí el archivo. Si Android lo pide, permití «Instalar apps desconocidas» para tu navegador o gestor de archivos.
3. Abrí **Ordis**.

Requiere Android 8.0 (API 26) o superior.

## Cómo conseguir una API key gratis de Gemini

1. Entrá a **[aistudio.google.com](https://aistudio.google.com)** con tu cuenta de Google.
2. Tocá **Get API key** → **Create API key**.
3. Copiá la key, pegala en la app Ordis y tocá **Guardar**.

La key queda guardada solo en tu teléfono (no se sube a ningún lado salvo a la API de Google al preguntar). El plan gratuito tiene límites por minuto y por día; si los pasás, Ordis te avisa.

Desde v0.3.0 el modelo por defecto es **Rápido** (`gemini-flash-lite-latest`); también podés elegir **Equilibrado** (`gemini-flash-latest`) o escribir uno **Personalizado** (ej. `gemini-2.5-flash`). Si Google retira el modelo, la app busca sola otro flash disponible para tu clave. Las respuestas llegan en streaming (el texto aparece y se lee en voz alta oración por oración) y, con «Mostrar tiempos», debajo de cada respuesta ves cuánto tardó la wiki y Gemini.

## Permisos

| Permiso | Para qué |
|---|---|
| Mostrar sobre otras apps | Dibujar la burbuja y el chat encima del juego. |
| Notificaciones (Android 13+) | Mostrar la notificación fija del servicio (con botón «Detener»). |
| Servicio en primer plano | Que Android no mate la burbuja mientras jugás. |
| Internet | Consultar la wiki, warframestat.us y Gemini. |
| Micrófono | Hablarle a Ordis con 🎤. Se pide al abrir la app (o con «Dar permiso de micrófono»). Sin este permiso todo lo demás funciona igual. |

### Notas sobre la voz

- El reconocimiento usa el servicio de voz de Google del teléfono: suele necesitar internet y la app de Google activa.
- En Android 14, para usar el micrófono desde la burbuja, iniciala desde la app con el permiso ya concedido. Si diste el permiso con la burbuja ya andando, abrí la app Ordis un momento y se habilita solo.
- La calidad de la voz depende de las voces instaladas. Podés bajar voces en español en **Ajustes → Sistema → Idiomas → Salida de texto a voz** (motor de Google → Instalar datos de voz → Español).

## Compilar

El APK se compila solo con GitHub Actions en cada push a `main` (`.github/workflows/build.yml`) y se publica en el release `latest`. Localmente:

```bash
./gradlew assembleDebug
```

## Hoja de ruta

- **Etapa 1:** burbuja flotante + chat de texto + wiki + estado del mundo + Gemini.
- **Etapa 2 (esta):** voz de entrada (mantener para hablar) y salida (TTS del sistema), respuestas más rápidas. Sin clonar voces de personajes ni actores de DE.
- **Etapa 3:** modo Lotus, atajos rápidos (Baro, fisuras, incursión, ciclos) y avisos de alertas/invasiones interesantes.
