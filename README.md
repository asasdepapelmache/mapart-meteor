# mapart-meteor

Addon de Meteor (Minecraft 1.21.11) que constrói mapart sozinho a partir de uma schematic do Litematica, no estilo do `#build` do Baritone, com as opções do meteor-litematica-printer.

## Instalar

Coloque na pasta `mods`:

- `mapart-meteor-0.1.0.jar`
- Meteor Client 1.21.11
- Litematica e MaLiLib
- `baritone-meteor-1.21.11.jar` (opcional)

Desative o módulo `printer` do meteor-litematica-printer enquanto usa este, senão os dois tentam colocar os mesmos blocos.

## Usar

1. Carregue o mapart no Litematica e selecione o placement.
2. Marque os baús com os materiais: olhe para cada um e use `.mapart chest add`.
3. Fique em um lugar sólido encostado no mapart.
4. Ative o módulo `mapart-builder` (categoria Mapart) ou use `.mapart start`.

Dá para parar e continuar quando quiser: o progresso é lido do próprio mundo.

| Comando | O que faz |
| --- | --- |
| `.mapart` | mostra o progresso |
| `.mapart start` / `stop` | liga / desliga |
| `.mapart materials` | lista o que ainda falta juntar |
| `.mapart chest add` / `remove` | marca / desmarca o baú que você está olhando |
| `.mapart chest list` / `clear` | lista / apaga os baús |

## Opções principais

- **printing-range, printing-delay, blocks/tick, swing, rotate, return-slot, air-place, place-through-wall, advanced**: iguais às do printer.
- **movement**: `Baritone` usa o Baritone (e cai no `Walk` se ele não estiver instalado), `Walk` anda sozinho sem Baritone, `None` só coloca os blocos enquanto você anda.
- **build-order**: `Lines` faz faixas em zigue-zague, `Nearest` vai sempre no bloco que falta mais perto.
- **break-wrong-blocks**: quebra blocos errados no lugar do mapart (desligado por padrão).

Enquanto o módulo está ligado, o Baritone fica proibido de quebrar e colocar blocos por conta própria. As configurações dele voltam ao normal quando o módulo desliga.

## Limites

- Com `air-place` desligado, cada bloco precisa encostar em outro. Mapart com escada (staircase) normalmente precisa de `air-place` ligado.
- Areia, cascalho e concreto em pó precisam de um bloco embaixo; se a schematic não tiver esse apoio, eles são pulados.
- Água e outros blocos sem item são ignorados.

## Compilar

Precisa de um JDK 21.

```
./gradlew build
./gradlew mapartTest
```

O jar sai em `build/libs`. O segundo comando abre o Minecraft e constrói mapas de teste; use `-PnoBaritone` para testar sem Baritone.

## Licença

GPL-3.0. As opções de colocação são baseadas no [meteor-litematica-printer](https://github.com/kkllffaa/meteor-litematica-printer).
