"""CLI for the current user's explicitly enabled desktop viewer bridge."""
import argparse
import json
import sys
from command_bridge import request

def main():
    parser=argparse.ArgumentParser(description="Comandos locais limitados do visualizador")
    sub=parser.add_subparsers(dest="command",required=True)
    sub.add_parser("status")
    fs=sub.add_parser("fullscreen");fs.add_argument("value",choices=("on","off"))
    sub.add_parser("stop")
    args=parser.parse_args()
    try:result=request(args.command,getattr(args,"value",None))
    except Exception:
        print("Ponte indisponível ou comando recusado.",file=sys.stderr)
        return 1
    print(json.dumps(result,ensure_ascii=False,sort_keys=True))
    return 0

if __name__=="__main__":raise SystemExit(main())
