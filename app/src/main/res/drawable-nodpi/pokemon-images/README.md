# Imágenes de Pokémon para salas

Coloca las imágenes directamente en la carpeta:

`app/src/main/res/drawable-nodpi/`

Usa formato PNG o WebP y el nombre:

`pokemon_<nombre_en_minusculas_con_guiones_bajos>.png`

La app busca el recurso usando el nombre inglés del jefe que entrega el catálogo Leak Duck. Ejemplos:

- `Mega Charizard X` → `pokemon_mega_charizard_x.webp`
- `Tapu Koko` → `pokemon_tapu_koko.png`
- `Type: Null` → `pokemon_type_null.webp`
- `Great Tusk` → `pokemon_great_tusk.webp`

Reglas:
- Todo en minúsculas.
- Sin espacios: reemplázalos por guion bajo.
- Sin tildes ni caracteres especiales.
- Prefijo obligatorio `pokemon_`.
- La extensión puede ser `.png` o `.webp`.
- Usa imágenes cuadradas, preferiblemente 256×256 o 384×384 px, con fondo transparente.
- No agregues las imágenes dentro de esta carpeta `pokemon-images`; esta carpeta contiene esta guía. Android solo reconoce recursos dentro de `drawable-nodpi` directamente.

Si el nombre del Pokémon no coincide con el nombre del catálogo, usa el nombre inglés exacto del catálogo para construir el archivo.
