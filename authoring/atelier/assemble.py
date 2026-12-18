from pipeline import *
from arch import *
from horizon import *
from atelier import *
from garden import *
from gallery import *
architecture()
props()
garden()
gallery()
rear()
from facade import *
exterior()
horizon()
build(int(sys.argv[1]) if len(sys.argv)>1 else 20,"out" in sys.argv,"stats" in sys.argv)
preview("front")
preview("back",target=(.01,1.47,2))

