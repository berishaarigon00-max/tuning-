import tempfile
import unittest
from pathlib import Path

from autotuner import advisor, datalog, dyno
from autotuner.obd import OBD
from autotuner.simulator import SimulatedAdapter


class FakeAdapter:
    """Gibt vorgefertigte Antworten zurück (wie ein echter Adapter, inkl. Störzeilen)."""

    def __init__(self, answers):
        self.answers = answers

    def send(self, cmd):
        return self.answers.get(cmd, "NO DATA\r\r")

    def close(self):
        pass


def connected(adapter):
    obd = OBD(adapter)
    obd.connect()
    return obd


class ObdDecoding(unittest.TestCase):
    def test_sim_basics(self):
        obd = connected(SimulatedAdapter(realtime=False))
        self.assertTrue(obd.is_can)
        self.assertEqual(obd.read_vin(), "WVWZZZAUZJW123456")
        self.assertEqual(obd.read_calibration_ids(), ["8V0906259H  0002"])
        self.assertEqual(obd.read_cvns(), ["1A2B3C4D"])
        self.assertEqual(obd.read_dtcs()[0][0], "P0420")
        self.assertTrue(obd.clear_dtcs())
        self.assertEqual(obd.read_dtcs(), [])
        self.assertAlmostEqual(obd.read("rpm"), 850, delta=1)

    def test_formulas_and_noise(self):
        answers = {
            "ATZ": "\r\rELM327 v1.5\r\r", "ATDPN": "A3\r", "ATDP": "ISO 9141-2\r",
            "0100": "SEARCHING...\r41 00 9C 3F 80 10\r",
            "010C": "41 0C 1A F8\r", "0105": "41 05 7B\r", "010E": "41 0E 90\r",
            "0106": "41 06 70\r", "0103": "41 03 00 00\r",
            "03": "43 01 33 00 00 00 00\r",
            "0902": "49 02 01 00 00 00 57\r49 02 02 56 57 5A 5A\r49 02 03 5A 41 55 5A\r49 02 04 4A 57 31 32\r49 02 05 33 34 35 36\r",
        }
        obd = connected(FakeAdapter({**answers, **{c: "OK\r" for c in ("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")}}))
        self.assertFalse(obd.is_can)
        self.assertEqual(obd.read("rpm"), 1726.0)
        self.assertEqual(obd.read("coolant"), 83)
        self.assertEqual(obd.read("timing"), 8.0)
        self.assertAlmostEqual(obd.read("stft"), -12.5)
        self.assertEqual(obd.read_dtcs()[0][0], "P0133")
        self.assertEqual(obd.read_vin(), "WVWZZZAUZJW123456")
        self.assertIsNone(obd.read("oil"))  # nicht unterstützt


class Dyno(unittest.TestCase):
    def test_estimate_matches_simulated_engine(self):
        for hp in (150, 245, 400):
            sim = SimulatedAdapter(peak_hp=hp, realtime=False)
            obd = connected(sim)
            with tempfile.TemporaryDirectory() as d:
                path = Path(d) / "run.csv"
                sim.restart_cycle()
                datalog.record(obd, path, datalog.DYNO_KEYS, 25, clock=sim.sim_time)
                res = dyno.analyze(datalog.load(path), dyno.CarParams(mass_kg=sim.mass))
            self.assertAlmostEqual(res.peak_hp, hp, delta=hp * 0.06, msg=res.summary())

    def test_no_pull(self):
        rows = [{"t": i * 0.1, "rpm": 850.0, "speed": 0.0, "throttle": 0.0} for i in range(50)]
        with self.assertRaises(ValueError):
            dyno.analyze(rows)


class Advisor(unittest.TestCase):
    def test_vin(self):
        car = advisor.decode_vin("WBA8E9C50GK123456")
        self.assertEqual(car["brand"], "BMW")
        self.assertEqual(car["year"], 2016)
        self.assertTrue(any("bootmod3" in t[0] for t in advisor.recommend_tools("BMW")))
        self.assertEqual(advisor.recommend_tools("Tesla"), [])
        self.assertTrue(advisor.recommend_tools(None))  # unbekannte Marke -> generische Tools

    def test_health(self):
        good = advisor.health_check({"coolant": 90, "stft": 1, "ltft": 2, "voltage": 13.8}, [], [])
        self.assertTrue(good.ok)
        bad = advisor.health_check({"coolant": 90, "stft": 10, "ltft": 9, "voltage": 12.0},
                                   [("P0301", "")], [])
        self.assertFalse(bad.ok)
        self.assertEqual(sum(1 for c in bad.checks if c[0] == "FEHLER"), 3)

    def test_stage1(self):
        est = advisor.stage1_estimate(150, 250, "turbo_diesel")
        self.assertEqual(est["hp"], (177, 195))


if __name__ == "__main__":
    unittest.main()
