"""Host regression tests for the OPRA-to-graphic conversion (no device needed)."""
import copy
import json
import math
import unittest
import earphone_catalog as catalog


def band(kind='peak_dip', frequency=1000, gain=6, q=0.71):
    return dict(type=kind, frequency=frequency, gain_db=gain, q=q)


class FilterTests(unittest.TestCase):
    def test_peak_center_matches_gain_and_reciprocal_cancels(self):
        for gain in (-12, -3, 0, 6, 12):
            b = band(gain=gain)
            self.assertAlmostEqual(gain, catalog.response([catalog.coefficients(b)], 1000), places=9)
            inverse = band(gain=-gain)
            filters = list(map(catalog.coefficients, [b, inverse]))
            for frequency in (22, 31.25, 125, 1000, 4000, 8000):
                self.assertAlmostEqual(0, catalog.response(filters, frequency), places=8)

    def test_shelves_have_expected_endpoints_and_half_gain_at_center(self):
        for kind, low, high in [('low_shelf', 6, 0), ('high_shelf', 0, 6)]:
            filters = [catalog.coefficients(band(kind=kind))]
            self.assertAlmostEqual(low, catalog.response(filters, 0), places=8)
            self.assertAlmostEqual(high, catalog.response(filters, 24000), places=8)
            self.assertAlmostEqual(3, catalog.response(filters, 1000), places=8)

    def test_zero_gain_has_no_correction(self):
        for kind in ('peak_dip', 'low_shelf', 'high_shelf'):
            eq = dict(type='parametric_eq', parameters=dict(gain_db=-12, bands=[band(kind=kind,gain=0)]))
            self.assertEqual([0]*9, catalog.graphic(eq))

    def test_preamp_does_not_change_graphic_shape(self):
        eq = dict(type='parametric_eq', parameters=dict(gain_db=-6, bands=[band()]))
        first = catalog.graphic(eq)
        eq['parameters']['gain_db'] = -15
        self.assertEqual(first, catalog.graphic(eq))
        self.assertEqual(9, len(first))
        self.assertGreater(first[5], first[0])
        self.assertTrue(all(v % 10 == 0 for v in first))

    def test_invalid_filters_fail_closed(self):
        for bad in [band(kind='high_pass'),band(q=0),band(frequency=0),band(frequency=24000),
                    band(gain=math.nan),band(gain=math.inf),band(frequency=True)]:
            with self.assertRaises(ValueError): catalog.coefficients(bad)

    def test_manifest_is_licensed_and_identifiers_are_unique(self):
        payload = json.loads(catalog.INPUT.read_text(encoding='utf8'))
        self.assertEqual('CC-BY-SA-4.0', payload['license'])
        profiles = payload['profiles']
        ids = [p['model']+'/'+p['anc'] for p in profiles]
        self.assertEqual(145,len(ids))
        self.assertEqual(len(ids),len(set(ids)))
        self.assertEqual(114,len({p['model'] for p in profiles}))
        self.assertFalse(any('buds4' in p['model'] for p in profiles))
        self.assertEqual({'UNSPECIFIED'}, {p['anc'] for p in profiles if p['model']=='galaxy-buds3-pro'})

    def test_missing_mode_and_modified_source_are_rejected(self):
        payload = json.loads(catalog.INPUT.read_text(encoding='utf8'))
        payload['profiles'] = [next(p for p in payload['profiles'] if p['model']=='galaxy-buds3-pro')]
        payload['profiles'][0]['anc'] = 'ON'
        with self.assertRaisesRegex(ValueError,'Unspecified source mode'): catalog.render(payload)
        payload = copy.deepcopy(payload)
        payload['profiles'][0]['eq']['parameters']['bands'][0]['gain_db'] += 1
        with self.assertRaisesRegex(ValueError,'fingerprint mismatch'): catalog.render(payload)

    def test_generated_catalog_and_attribution_are_reproducible(self):
        payload = json.loads(catalog.INPUT.read_text(encoding='utf8'))
        for path,expected in catalog.render(payload).items():
            self.assertEqual(expected.encode('utf8'),path.read_bytes(),str(path))


if __name__ == '__main__':
    unittest.main()
