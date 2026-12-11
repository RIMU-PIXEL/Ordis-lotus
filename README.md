# Ordis-lotus

**Ordis** es una app de Android que pone a Ordis, el cefalón de tu nave, flotando sobre Warframe como una burbuja. Le tocás, le preguntás lo que quieras del juego y te responde en castellano rioplatense, con datos de la wiki oficial y del estado del mundo en vivo.

> Proyecto de fans, sin afiliación con Digital Extremes. Warframe y Ordis son marcas de Digital Extremes.

## Qué hace (Etapa 1)

- **Burbuja flotante** que se dibuja encima de cualquier app (incluido el juego). La arrastrás y se pega al borde.
- **Panel de chat** compacto: tocás la burbuja, escribís la pregunta y Ordis contesta. Se cierra con ✕, con Atrás o tocando de nuevo la burbuja.
- **Cerebro**:
  - Busca en la wiki oficial ([wiki.warframe.com](https://wiki.warframe.com)) y usa las 1-2 páginas más relevantes como contexto.
  - Si la pregunta habla de cosas en vivo (Baro, fisuras, incursión/sortie, cacería de arconte, ciclos de Cetus/Vallis/Cambion, Nightwave, alertas, invasiones, Camino de Acero, Duviri), consulta [warframestat.us](https://api.warframestat.us/pc/?language=es).
  - Le pasa todo a **Google Gemini** (con tu propia API key gratuita) para armar la respuesta, con la personalidad de Ordis.
  - Si el dato no está en el contexto, Ordis te lo dice en lugar de inventar.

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

El modelo por defecto es `gemini-flash-latest`. Si Google lo retira, la app busca sola otro modelo flash disponible para tu clave. Dejá el campo «Modelo» vacío salvo que quieras forzar uno (ej. `gemini-2.5-flash`).

## Permisos

| Permiso | Para qué |
|---|---|
| Mostrar sobre otras apps | Dibujar la burbuja y el chat encima del juego. |
| Notificaciones (Android 13+) | Mostrar la notificación fija del servicio (con botón «Detener»). |
| Servicio en primer plano | Que Android no mate la burbuja mientras jugás. |
| Internet | Consultar la wiki, warframestat.us y Gemini. |

## Compilar

El APK se compila solo con GitHub Actions en cada push a `main` (`.github/workflows/build.yml`) y se publica en el release `latest`. Localmente:

```bash
./gradlew assembleDebug
```

## Hoja de ruta

- **Etapa 1 (esta):** burbuja flotante + chat de texto + wiki + estado del mundo + Gemini.
- **Etapa 2:** voz de entrada y salida (reconocimiento de voz y TTS del sistema con un filtro estilo cefalón). Sin clonar voces de personajes ni actores de DE.
- **Etapa 3:** modo Lotus, atajos rápidos (Baro, fisuras, incursión, ciclos) y avisos de alertas/invasiones interesantes.
