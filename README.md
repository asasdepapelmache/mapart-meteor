# mapart-meteor

Addon de Meteor (Minecraft 1.21.11) que constrói mapart sozinho a partir de uma schematic do Litematica, no estilo do `#build` do Baritone, com as opções do meteor-litematica-printer.

## Instalar

Coloque na pasta `mods`:

- `mapart-meteor-0.3.0.jar`
- Meteor Client 1.21.11
- Litematica e MaLiLib
- `baritone-meteor-1.21.11.jar` (opcional)

Desative o módulo `printer` do meteor-litematica-printer enquanto usa este, senão os dois tentam colocar os mesmos blocos.

## Usar

1. Carregue o mapart no Litematica e selecione o placement.
2. Abra `.mapart gui` (ou o botão nas opções do módulo) e marque de onde vem cada cor.
3. Fique em um lugar sólido encostado no mapart.
4. Ative o módulo `mapart-builder` (categoria Mapart) ou use `.mapart start`.

### Baús e dupers por cor

A tela lista todas as cores do mapa. Clique em **Marcar** e, no mundo, clique com o direito:

- num **baú, barril ou shulker**: ele abre e pega só aquela cor;
- no **chão**: ele fica ali recolhendo os itens que o duper joga.

**Marcar as cores que faltam, em sequência** pede uma cor depois da outra. **Baú com vários blocos** serve para baús misturados.

Quando um duper está sem itens, o bot espera um pouco (`duper-wait`), segue com as outras cores e volta depois (`duper-recheck`).

### Carpetes que sobram

Com **Jogar fora** ligado (na tela, ou `drop-unused-carpets`), o bot descarta os carpetes de cores que o mapa selecionado não vai mais usar. **Marcar lixeira** escolhe o lugar; sem lixeira, ele procura um canto fora do mapa e longe dos baús. Outros itens nunca são jogados fora.

Dá para parar e continuar quando quiser: o progresso é lido do próprio mundo.

| Comando | O que faz |
| --- | --- |
| `.mapart` | mostra o progresso |
| `.mapart start` / `stop` | liga / desliga |
| `.mapart pause` | pausa / continua (também dá para escolher uma tecla em `pause-key`) |
| `.mapart gui` | abre a tela de baús e dupers |
| `.mapart materials` | lista o que ainda falta juntar |
| `.mapart chest add` / `remove` | marca como baú misturado / desmarca o baú que você está olhando |
| `.mapart chest list` / `clear` | lista / apaga tudo que foi marcado |

## Opções principais

- **printing-range, printing-delay, blocks/tick, swing, rotate, return-slot, air-place, place-through-wall, advanced**: iguais às do printer.
- **movement**: `Baritone` usa o Baritone (e cai no `Walk` se ele não estiver instalado), `Walk` anda sozinho sem Baritone, `None` só coloca os blocos enquanto você anda.
- **route**: `Smart` vai pelo menor caminho sem deixar buracos para trás, `Lines` faz faixas em zigue-zague.
- **sprint-jump**: corre pulando em trechos retos (só no modo `Walk`, gasta mais fome).
- **restock-free-slots**: quanto espaço livre precisa ter para ele ir buscar mais. Antes disso ele usa as cores que já tem.
- **pickup-items**: pega do chão os blocos que o mapa precisa.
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
