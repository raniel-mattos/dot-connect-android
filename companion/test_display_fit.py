import unittest
from types import SimpleNamespace
from threading import Event
from unittest.mock import Mock, patch
import viewer
from display_fit import fit_size, ppm_size, scale_ppm, DISPLAY_PIXELS, DISPLAY_SIDE


class FitTest(unittest.TestCase):
    def test_portrait_and_landscape(self):
        self.assertEqual(fit_size(400,720,400,650),(361,650))
        self.assertEqual(fit_size(720,400,800,400),(720,400))
        self.assertEqual(fit_size(720,400,1000,800),(1000,555))

    def test_resize_and_bound(self):
        for w,h in ((400,720),(720,400),(1920,1080),(1080,1920)):
            for vw,vh in ((290,240),(720,820),(1920,1050),(1000000,1000000)):
                rw,rh=fit_size(w,h,vw,vh)
                self.assertLessEqual(rw,min(vw,DISPLAY_SIDE))
                self.assertLessEqual(rh,min(vh,DISPLAY_SIDE))
                self.assertLessEqual(rw*rh,DISPLAY_PIXELS)
                self.assertLessEqual(abs(rw*h-rh*w),max(w,h))
        self.assertIsNone(fit_size(400,720,0,1))
        with self.assertRaises(ValueError):fit_size(3000,3000,200,300)

    def test_actual_native_scale_and_full_pixels(self):
        # Odd stride and four distinct edge colors: no crop or orientation flip.
        w,h=101,201
        source=bytearray(w*h*3)
        for y in range(h):
            for x in range(w):
                color=(255,0,0) if x<w//2 and y<h//2 else (0,255,0) if x>=w//2 and y<h//2 else (0,0,255) if x<w//2 else (255,255,255)
                i=(y*w+x)*3;source[i:i+3]=bytes(color)
        data=f"P6\n{w} {h}\n255\n".encode()+source
        for vw,vh in ((160,90),(800,900),(90,160)):
            scaled=scale_ppm(data,vw,vh)
            rw,rh,off=ppm_size(scaled)
            self.assertEqual((rw,rh),fit_size(w,h,vw,vh))
            def pixel(x,y):return tuple(scaled[off+3*(y*rw+x):off+3*(y*rw+x)+3])
            for actual,expected in [(pixel(0,0),(255,0,0)),(pixel(rw-1,0),(0,255,0)),
                                    (pixel(0,rh-1),(0,0,255)),(pixel(rw-1,rh-1),(255,255,255))]:
                self.assertTrue(all(abs(a-b)<=5 for a,b in zip(actual,expected)), (actual,expected))
        self.assertIs(scale_ppm(data,w,h),data)
        for invalid in (b"",b"P6\n9999 9999\n255\n",data[:-1]):
            with self.assertRaises(ValueError):scale_ppm(invalid,200,300)

    def test_clear_and_stop_while_resizing(self):
        v=viewer.Viewer.__new__(viewer.Viewer)
        v.clear_pairing=Mock()
        v.image=Mock()
        v.image.winfo_width.return_value=600
        v.image.winfo_height.return_value=400
        v.image_item=1; v.active_view=True
        v.session=viewer.Session("192.168.1.2")
        v.source_epoch=v.session.epoch
        v.photo=object();v.source_frame=b"frame";v.resize_pending=True
        def scale(*args):
            v.session.stop_event.set()
            return b"scaled"
        with patch.object(viewer,"scale_ppm",side_effect=scale), patch.object(viewer,"tk",Mock(),create=True) as tk:
            v.draw_frame(v.session)
            tk.PhotoImage.assert_not_called()
        v.image.itemconfigure.assert_called_once_with(1,image="")
        self.assertIsNone(v.photo)
        self.assertIsNone(v.source_frame)
        self.assertFalse(v.resize_pending)
        # A configure event after stop cannot resurrect stored pixels.
        v.resized(SimpleNamespace(width=400,height=300))
        v.draw_frame(v.session)
        v.image.itemconfigure.assert_called_once_with(1,image="")

    def test_config_epoch_during_resize_and_stale_frame(self):
        v=viewer.Viewer.__new__(viewer.Viewer)
        v.clear_pairing=Mock()
        v.image=Mock()
        v.image.winfo_width.return_value=600
        v.image.winfo_height.return_value=400
        v.image_item=1; v.active_view=True
        v.session=viewer.Session("192.168.1.2")
        v.source_epoch=v.session.epoch
        v.photo=object();v.source_frame=b"portrait";v.resize_pending=True
        def scale(*args):
            v.session.invalidate_frame()
            return b"scaled"
        with patch.object(viewer,"scale_ppm",side_effect=scale), patch.object(viewer,"tk",Mock(),create=True) as tk:
            v.draw_frame(v.session)
            tk.PhotoImage.assert_not_called()
        v.image.itemconfigure.assert_called_once_with(1,image="")
        self.assertIsNone(v.source_frame)
        self.assertIsNone(v.source_epoch)
        v.resized(SimpleNamespace(width=500,height=300))
        v.draw_frame(v.session)
        v.image.itemconfigure.assert_called_once()


if __name__=="__main__":unittest.main()
