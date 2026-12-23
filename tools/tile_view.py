"""Live window for the Mindustry Coach tile exporter."""
import time
import tkinter as tk
from tkinter import filedialog, messagebox
from PIL import ImageTk
from tile_data import Watcher, read
from tile_maps import Maps, BG, CARD, TEXT, DIM, GOLD, ORES, COLORS, TINT
from pathlib import Path


def save_grid(args, names):
    maps = Maps(read(Path(args.file), args.no_flip), names, args.cmap)
    sheet, _ = maps.render(args.dpi*12, args.dpi*7)
    sheet.save(args.save, dpi=(args.dpi, args.dpi))


class Viewer:
    def __init__(self, args, names):
        self.watch = Watcher(args)
        self.names, self.cmap = names, args.cmap
        self.maps = self.focus = self.pending = self.pointer = None
        self.boxes = {}
        self.paused = False
        self.zoom, self.center = 1, (.5, .5)
        root = self.root = tk.Tk()
        root.title("Mindustry Coach  /  Tile viewer")
        root.geometry("1280x800")
        root.minsize(890, 520)
        root.configure(bg=BG)
        bar = tk.Frame(root, bg=BG)
        bar.pack(fill="x", padx=16, pady=(13, 3))

        def label(parent, text, color=DIM, size=10):
            return tk.Label(parent, text=text, bg=BG, fg=color, font=("Segoe UI",size))

        label(bar, "◆", GOLD, 15).pack(side="left")
        label(bar, "Mindustry Coach", TEXT, 15).pack(side="left",padx=8)
        self.size = label(bar, "")
        self.size.pack(side="left",padx=10)

        def button(text, fn):
            b = tk.Button(bar, text=text, command=fn, relief="flat", borderwidth=0,
                          bg=CARD, fg=TEXT, activebackground=GOLD, activeforeground=BG,
                          font=("Segoe UI",10), padx=14, pady=5, cursor="hand2")
            b.pack(side="right",padx=3)
            return b

        button("Save PNG", self.save)
        self.pause = button("Pause", self.toggle)
        self.back = button("Overview", self.reset)
        self.status = label(bar, "")
        self.status.pack(side="right",padx=12)
        self.hint = label(root, "")
        self.hint.pack(side="bottom",fill="x",pady=(5,10))
        legend = tk.Frame(root,bg=BG)
        legend.pack(side="bottom",pady=3)
        for text, color in zip(ORES+["Built","Friendly","Enemy"], COLORS+[TINT[k] for k in ("built","friendly_core","enemy_core")]):
            label(legend,"■",color,11).pack(side="left")
            label(legend,text,size=9).pack(side="left",padx=(0,12))
        self.view = tk.Label(root,bg=BG,fg=DIM,font=("Segoe UI",11),bd=0,highlightthickness=0,
                             text=f"Waiting for a map export\n{args.file}",width=1,height=1)
        self.view.pack(fill="both",expand=True)
        self.view.bind("<Configure>",self.resize)
        self.view.bind("<Motion>",self.motion)
        self.view.bind("<Leave>",lambda e:self.motion(None))
        self.view.bind("<Button-1>",self.select)
        self.view.bind("<MouseWheel>",self.wheel)
        root.bind("<Escape>",lambda e:self.reset())
        root.bind("<space>",lambda e:self.toggle())
        self.poll()

    def run(self):
        self.root.mainloop()

    def resize(self, event):
        if self.pending:
            self.root.after_cancel(self.pending)
        self.pending = self.root.after(70,self.draw)

    def toggle(self):
        self.paused = not self.paused
        self.pause.config(text="Resume" if self.paused else "Pause")
        self.update_status()

    def update_status(self):
        t = self.watch.timestamp
        state = "Paused" if self.paused else self.watch.error
        if not state:
            state = "Live" if t and time.time()-t < 4 else "Last export"
        stamp = time.strftime("%H:%M:%S",time.localtime(t)) if t else ""
        self.status.config(text=f"●  {state}   {stamp}",fg=TINT["friendly_core"] if state=="Live" else GOLD)

    def poll(self):
        if not self.paused and self.watch.update():
            maps = Maps(self.watch.data,self.names,self.cmap)
            if not self.maps or (maps.w,maps.h)!=(self.maps.w,self.maps.h) or self.focus not in maps.images:
                self.focus, self.zoom = None, 1
            self.maps = maps
            self.size.config(text=f"{maps.w} × {maps.h}    /    {maps.w*maps.h:,} tiles")
            self.draw()
        self.update_status()
        self.root.after(200,self.poll)

    def draw(self):
        self.pending = None
        w,h = self.view.winfo_width(),self.view.winfo_height()
        if not self.maps or w<100 or h<100:
            return
        self.sheet,self.boxes = self.maps.render(w,h,self.focus,self.zoom,self.center)
        self.photo = ImageTk.PhotoImage(self.sheet)
        self.view.config(image=self.photo)
        self.back.config(state="normal" if self.focus else "disabled")
        self.motion(self.pointer)

    def hit(self,event):
        if event:
            for name,(x,y,w,h,sx,sy,sw,sh) in self.boxes.items():
                if x<=event.x<x+w and y<=event.y<y+h:
                    return name,sx+(event.x-x)*sw//w,sy+(event.y-y)*sh//h

    def motion(self,event):
        self.pointer = event
        hit = self.hit(event)
        self.view.config(cursor="hand2" if hit else "")
        hint = "Scroll to zoom   /   Click to center   /   Esc for overview" if self.focus else "Click a map to enlarge   /   Space to pause"
        if hit:
            _,x,y = hit
            world_y = y if self.watch.flip else self.maps.h-1-y
            hint = f"X {x}   Y {world_y}     |     {self.maps.inspect(x,y)}       ·       {hint}"
        self.hint.config(text=hint)

    def select(self,event):
        hit = self.hit(event)
        if hit:
            self.focus,x,y = hit
            self.center = ((x+.5)/self.maps.w,(y+.5)/self.maps.h)
            self.draw()

    def wheel(self,event):
        if self.focus and self.hit(event):
            self.zoom = min(32,max(1,self.zoom*(2 if event.delta>0 else .5)))
            self.select(event)

    def reset(self):
        self.focus,self.zoom = None,1
        self.draw()

    def save(self):
        if not self.maps:
            return
        path = filedialog.asksaveasfilename(defaultextension=".png",filetypes=[("PNG","*.png")])
        if path:
            try:
                self.sheet.save(path)
            except OSError as exc:
                messagebox.showerror("Could not save PNG",str(exc))
