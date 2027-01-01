import sys, torch
sys.path.insert(0, '/home/user/teclado-es/src')
from transformador import ModeloTransformador
m = ModeloTransformador('/home/user/teclado-es/modelos/transformador_base_fp16.pt')
red = m.red.float()
with torch.no_grad():   # mismos pesos int8 que el .tecl
    for n, p in red.named_parameters():
        if p.dim() == 2 and not n.startswith('pos'):
            e = p.abs().amax(1).clamp(min=1e-12) / 127; p.copy_(torch.round(p / e[:, None]).clamp(-127, 127) * e[:, None])
ok = tot = 0; largos = []
for l in open(sys.argv[1]):
    v, top = l.rstrip('\n').split('\t')
    ids = [int(x) for x in v.split()]; top = [int(x) for x in top.split()]
    with torch.no_grad():
        lg = red(torch.tensor([ids]))[0, -1]; lg[:2] = -1e9
    ok += lg.topk(3).indices.tolist() == top; tot += 1; largos.append(len(ids))
print(f'ventanas: {tot} (de {min(largos)} a {max(largos)} posiciones, media {sum(largos)/len(largos):.0f}) · mismas 3 sugerencias que PyTorch: {100*ok/tot:.1f} %')
